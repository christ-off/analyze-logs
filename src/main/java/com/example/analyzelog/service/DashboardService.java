package com.example.analyzelog.service;

import com.example.analyzelog.config.RefererFilterProperties;
import com.example.analyzelog.config.UriStemFilterProperties;
import com.example.analyzelog.config.UriStemGroupProperties;
import com.example.analyzelog.model.AsnResultTypeCount;
import com.example.analyzelog.model.BlockedUserAgent;
import com.example.analyzelog.model.BotUaRequest;
import com.example.analyzelog.model.CountryResultTypeCount;
import com.example.analyzelog.model.CountryClientCounts;
import com.example.analyzelog.model.CountryStats;
import com.example.analyzelog.model.CoverUserAgent;
import com.example.analyzelog.model.DailyNameCount;
import com.example.analyzelog.model.DailyResultTypeCount;
import com.example.analyzelog.model.HumanTrafficStats;
import com.example.analyzelog.model.IdentityShift;
import com.example.analyzelog.model.NameCount;
import com.example.analyzelog.model.NameHumanTrafficStats;
import com.example.analyzelog.model.NameResultTypeCount;
import com.example.analyzelog.model.SiteConfigFetcher;
import com.example.analyzelog.model.SocialNetworkRequest;
import com.example.analyzelog.model.UnknownUaRequest;
import com.example.analyzelog.util.TimestampFormat;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@SuppressWarnings("java:S2077") // dynamic SQL parts are static constants or parameterized — no user input is concatenated
@Service
public class DashboardService {

    private static final String COUNT_FIELD = "count";
    private static final String FIELD_FUNCTION = "function";
    private static final String FIELD_ERROR = "error";
    private static final String FIELD_HUMAN = "human";
    private static final String FIELD_FEEDS = "feeds";
    private static final String AND_SEPARATOR = " AND ";
    private static final String SQL_AND_INDENT = "  AND ";
    private static final String COUNTRY_FILTER = "country = ?";
    private static final String UA_NAME_FILTER = "ua_name = ?";
    // cloudfront_logs.ua_name holds the classifier's label (static_ua.ua_label), and one label can
    // map to several rule rows — every Fediverse client is labelled 'Fediverse' — so group lookups
    // join a de-duplicated label→group mapping instead of joining on ua_name.
    static final String UA_GROUP_JOIN =
            "INNER JOIN (SELECT DISTINCT ua_label, ua_group FROM static_ua) s ON c.ua_name = s.ua_label";
    private static final String ASN_FILTER = "asn = ?";
    private static final String COL_TIMESTAMP = "timestamp";
    private static final String COL_CLIENT_IP = "client_ip";
    private static final String COL_URI_STEM = "uri_stem";
    private static final String COL_USER_AGENT = "user_agent";
    private static final String COL_COUNTRY = "country";
    private static final String COL_CATEGORY = "category";
    // Every ua_name variant of a browser (desktop and mobile) is "<Browser> / <OS>" — the Browsers
    // page aggregates across all of them regardless of OS. The LIKE match lives in one helper so the
    // WHERE filter and the CASE collapse cannot disagree about it.
    private static final List<String> BROWSERS = List.of("Chrome", "Edge", "Firefox", "Safari");

    private static String browserUaLike(String browser) {
        return "ua_name LIKE '" + browser + " / %'";
    }

    // Matches the "<OS>" half of the same "<Browser> / <OS>" convention, from the other end.
    private static String osSuffixLike(String os) {
        return "ua_name LIKE '% / " + os + "'";
    }

    private static final String BROWSER_UA_FILTER = BROWSERS.stream()
            .map(DashboardService::browserUaLike)
            .collect(Collectors.joining(" OR ", "(", ")"));
    // Collapses "<Browser> / <OS>" back to the browser name.
    private static final String BROWSER_NAME_EXPR = "CASE " + BROWSERS.stream()
            .map(b -> "WHEN " + browserUaLike(b) + " THEN '" + b + "'")
            .collect(Collectors.joining(" ")) + " END";
    // Handheld OS labels, mirroring what UserAgentClassifier.detectOs() assigns (it folds iPod
    // into "iPhone"). Kept local rather than referenced from the classifier: the architecture
    // guard caps this class's dependencies, and detectOs() is private.
    private static final List<String> MOBILE_OSES = List.of("iPhone", "iPad", "Android");

    // Same convention split by device: MOBILE_OSES are Mobile, every other OS is Desktop.
    private static final String DEVICE_TYPE_EXPR = "CASE " + MOBILE_OSES.stream()
            .map(os -> "WHEN " + osSuffixLike(os) + " THEN 'Mobile'")
            .collect(Collectors.joining(" ")) + " ELSE 'Desktop' END";
    private static final String SQL_SELECT_UA_NAME = "SELECT ua_name as name,\n";
    private static final String SQL_SELECT_COUNTRY = "SELECT country as code,\n";
    private static final String SQL_SELECT_ASN = "SELECT c.asn AS asn, i.name AS name, i.category AS category,\n";
    private static final String SQL_JOIN_ASN_INFO = "LEFT JOIN asn_info i ON i.asn = c.asn\n";
    private static final int UA_COUNTRIES_LIMIT = 10;
    private static final String RESULT_TYPE_EXCLUSION =
            "edge_response_result_type NOT IN ('Error'," + ResultTypeSql.FUNCTION_TYPE_LIST + ")";
    private static final String RESULT_TYPE_GROUP_EXPR =
            "CASE WHEN edge_response_result_type IN (" + ResultTypeSql.FUNCTION_TYPE_LIST + ") THEN 'Filtered' " +
            "WHEN edge_response_result_type IN (" + ResultTypeSql.HIT_TYPE_LIST + ") THEN 'Hit' " +
            "ELSE edge_response_result_type END";
    private static final RowMapper<BotUaRequest> BOT_UA_REQUEST_MAPPER = (rs, i) -> {
        return new BotUaRequest(
                Instant.parse(rs.getString(COL_TIMESTAMP)),
                rs.getString(COL_CLIENT_IP),
                rs.getString("asn"),
                rs.getString("name"),
                rs.getString(COL_CATEGORY),
                rs.getString(COL_URI_STEM),
                rs.getString("referer"),
                rs.getString("result_type"),
                countryOrDash(rs.getString(COL_COUNTRY)),
                rs.getInt("status"));
    };
    private static final RowMapper<NameCount> NAME_COUNT_MAPPER =
            (rs, _) -> new NameCount(rs.getString("name"), rs.getLong(COUNT_FIELD));
    private static final RowMapper<NameResultTypeCount> NAME_RESULT_TYPE_COUNT_MAPPER =
            (rs, _) -> new NameResultTypeCount(
                    rs.getString("name"),
                    rs.getLong("hit"), rs.getLong("miss"),
                    rs.getLong(FIELD_FUNCTION), rs.getLong(FIELD_ERROR));
    private static final RowMapper<SiteConfigFetcher> SITE_CONFIG_FETCHER_MAPPER =
            (rs, _) -> new SiteConfigFetcher(
                    rs.getString("name"),
                    rs.getLong("hit"), rs.getLong("miss"),
                    rs.getLong(FIELD_FUNCTION), rs.getLong(FIELD_ERROR),
                    rs.getLong("other_requests"));
    private static final RowMapper<DailyResultTypeCount> DAILY_RESULT_TYPE_COUNT_MAPPER =
            (rs, _) -> new DailyResultTypeCount(
                    LocalDate.parse(rs.getString("day")),
                    rs.getLong("hit"), rs.getLong("miss"),
                    rs.getLong(FIELD_FUNCTION), rs.getLong(FIELD_ERROR));
    private static final RowMapper<DailyNameCount> DAILY_NAME_COUNT_MAPPER =
            (rs, _) -> new DailyNameCount(
                    LocalDate.parse(rs.getString("day")), rs.getString("name"), rs.getLong(COUNT_FIELD));
    private static final RowMapper<CountryResultTypeCount> COUNTRY_RESULT_TYPE_COUNT_MAPPER =
            (rs, _) -> {
                String iso = rs.getString("code");
                return new CountryResultTypeCount(iso, resolveCountryLabel(iso),
                        rs.getLong("hit"), rs.getLong("miss"),
                        rs.getLong(FIELD_FUNCTION), rs.getLong(FIELD_ERROR));
            };
    private static final String URI_STEM_EXCLUSION_PREDICATE = "uri_stem NOT LIKE ?";
    private static final String RESULT_TYPE_SUMS = ResultTypeSql.RESULT_TYPE_SUMS;

    private static final String LIMIT_PARAM = "LIMIT ?\n";
    // Files real browsers never request on their own — a site owner may or may not
    // even publish some of these, so a hit is still a strong non-browser signal.
    private static final String SITE_CONFIG_PATHS_SQL_LIST =
            "'/robots.txt','/ads.txt','/sitemap.xml','/humans.txt','/security.txt'," +
            "'/.well-known/security.txt'," +
            "'/llms.txt','/ai.txt'";
    // Every ua_group considered a known bot — reused wherever "not a bot" or "known-bot identity" matters
    // (identityShiftingIps, the Human page's bot exclusion).
    private static final String SEARCH_BOTS_GROUP = "Search Bots";
    static final String BOT_UA_GROUPS_SQL_LIST = "'AI Bots','" + SEARCH_BOTS_GROUP + "','Other Bots'";
    // Every Fediverse client shares this one label (changeset 034), so cloudfront_logs.ua_name
    // holds 'Fediverse' for all of them — queries counting Fediverse traffic match on it directly.
    private static final String FEDIVERSE_LABEL = "Fediverse";
    // Paths Fediverse link-preview bots ping without fetching content — pings, not hits (most
    // served hits on '/' are these). Excluded from the Fediverse counts and from the shared
    // aggregations (UA-groups pie, Top UAs, Top URLs), but deliberately NOT from "Blocked
    // Fediverse", where a blocked ping is the signal.
    private static final String FEDIVERSE_PING_PATHS = "'/', '/index.html', '/apple-touch-icon.png'";
    // Row-level exclusion for queries mixing UAs (Top UAs table, Top URLs): drops only the
    // Fediverse requests on the ping paths. Queries already scoped to ua_name = 'Fediverse'
    // (the two Fediverse counts) inline "uri_stem NOT IN (...)" in their CASE instead. Applied
    // at those call sites only, not inside the shared helpers, so the URL/UA detail
    // drill-downs keep the raw rows.
    private static final String NOT_FEDIVERSE_PING =
            "NOT (ua_name = '" + FEDIVERSE_LABEL + "' AND uri_stem IN (" + FEDIVERSE_PING_PATHS + "))";
    // Countries page's Fediverse (ping paths excluded), search-bots and feeds columns count only
    // served requests (Hit/RefreshHit/Miss), excluding function/error responses.
    private static final String HIT_OR_MISS_TYPE_LIST = ResultTypeSql.HIT_TYPE_LIST + ",'Miss'";
    // Asset a real browser fetches only when actually rendering the page — any of the site's icon svgs
    // (the "written by a human" badge, tag, user...). A single one is enough since browsers may cache
    // some of them. The stylesheet is deliberately not required: browsers serve it from cache on return
    // visits, while scrapers do fetch it (without ever fetching the svgs).
    @SuppressWarnings("java:S1075") // fixed site path, not a deployment-specific URI
    private static final String HUMAN_EVIDENCE_SVG_PATTERN = "/assets/svgs/%.svg";
    // The iOS home-screen icon counts as evidence too; /favicon.ico deliberately does not.
    @SuppressWarnings("java:S1075") // fixed site path, not a deployment-specific URI
    private static final String HUMAN_EVIDENCE_ICON = "/apple-touch-icon.png";
    // Only Hit/Miss responses count as real traffic — Error and FunctionGeneratedResponse rows
    // (scanners, filtered requests) are excluded from these predicates. RefreshHit counts as a Hit.
    private static final String RESULT_TYPE_HIT_OR_MISS =
            "edge_response_result_type IN (" + ResultTypeSql.HIT_TYPE_LIST + ", 'Miss')";
    // A "page" request (uri_stem ending in '/') from a non-bot ua_group, corroborated by requests from
    // the same (client_ip, user_agent) for any evidence svg above, within +/-1h — the Human
    // page's definition of a genuine human page-view. Restricting to a 1h window (rather than "ever", as
    // trafficCategories()/categoryCaseExpr do) rules out a bot that later replays a human IP/UA pair long
    // after the human visit ended. Fediverse clients are excluded: they fetch pages that users share
    // (link previews), which is server behaviour, not a human visit. Both the page and the evidence svg must be served (Hit/Miss), same as
    // the pair classification in categoryCaseExpr.
    private static final String HUMAN_PAGE_FILTER =
            "uri_stem LIKE '%/'\n" +
            SQL_AND_INDENT + RESULT_TYPE_HIT_OR_MISS + "\n" +
            "  AND ua_name NOT IN (SELECT ua_label FROM static_ua WHERE ua_group IN (" + BOT_UA_GROUPS_SQL_LIST + "))\n" +
            "  AND ua_name <> '" + FEDIVERSE_LABEL + "'\n" +
            "  " + withinOneHourExistsClause("m1", humanEvidencePredicate("m1.uri_stem"));
    private static final String HUMAN_EVIDENCE_SVG_PREDICATE = humanEvidencePredicate("uri_stem");
    // Any pair (client_ip, user_agent) requesting one of these is classified as the 'Feeds' category.
    private static final String FEED_URI_LIST = "'/feed.xml','/rss.xml'";
    // Pair classification used to label rows (trafficCategories) and to scope human-traffic
    // stats to a UA or country (humanTrafficStats/countryHumanTrafficStats).
    // Built per-instance (rather than a static constant) because the 'Security' branch depends on the
    // configured uri-stem-groups flagged security: true.
    private static final String CATEGORY_CASE_EXPR_TEMPLATE = """
            CASE
                WHEN MAX(CASE WHEN uri_stem IN (%s) THEN 1 ELSE 0 END) = 1
                    THEN 'Feeds'
                WHEN MAX(CASE WHEN %s THEN 1 ELSE 0 END) = 1
                    THEN 'Security'
                WHEN MAX(CASE WHEN uri_stem LIKE '%%/' AND %s THEN 1 ELSE 0 END) = 1
                 AND MAX(CASE WHEN %s AND %s THEN 1 ELSE 0 END) = 1
                    THEN 'Probable human'
                WHEN MAX(CASE WHEN uri_stem = '/robots.txt' THEN 1 ELSE 0 END) = 1
                    THEN 'Declared bots'
                ELSE 'Other'
            END""";

    // strftime (not datetime()) keeps the 'T'/'Z' ISO-8601 shape of the stored timestamp column —
    // datetime() reformats to a space-separated string that would sort before/after it inconsistently in
    // the BETWEEN comparison below, since cloudfront_logs.timestamp is TEXT compared lexicographically.
    private static String humanEvidencePredicate(String column) {
        return "(" + column + " LIKE '" + HUMAN_EVIDENCE_SVG_PATTERN + "' OR " + column + " = '" + HUMAN_EVIDENCE_ICON + "')";
    }

    private static String withinOneHourExistsClause(String alias, String evidencePredicate) {
        return "AND EXISTS (\n" +
                "    SELECT 1 FROM cloudfront_logs " + alias + "\n" +
                "    WHERE " + alias + ".client_ip = cloudfront_logs.client_ip\n" +
                "      AND " + alias + ".user_agent = cloudfront_logs.user_agent\n" +
                "      AND " + evidencePredicate + "\n" +
                "      AND " + alias + ".edge_response_result_type IN (" + ResultTypeSql.HIT_TYPE_LIST + ", 'Miss')\n" +
                "      AND " + alias + ".timestamp BETWEEN strftime('%Y-%m-%dT%H:%M:%SZ', cloudfront_logs.timestamp, '-1 hour')\n" +
                "                                       AND strftime('%Y-%m-%dT%H:%M:%SZ', cloudfront_logs.timestamp, '+1 hour')\n" +
                "  )";
    }

    private static final String GROUP_BY_UA_NAME = "GROUP BY ua_name\n";
    private final String sqlUriByResultType;
    // Same as sqlUriByResultType, but "Security scans" is split into its report sections (ASN page only).
    private final String sqlAsnUriByResultType;
    private final List<UriStemGroupProperties.Group> securitySections;
    private static final String SQL_URI_RESULT_TYPE_GROUP_ORDER =
            "GROUP BY name\n" + ResultTypeSql.ORDER_BY_TOTAL_DESC + LIMIT_PARAM;
    private static final String SQL_DAILY_SELECT = """
            SELECT date(timestamp) as day,
            """ + RESULT_TYPE_SUMS + """

            FROM cloudfront_logs
            WHERE timestamp BETWEEN ? AND ?
            """;
    private static final String SQL_DAILY_GROUP_ORDER = """
            GROUP BY day
            ORDER BY day
            """;
    private final JdbcTemplate jdbc;
    private final EdgeLocationResolver edgeLocationResolver;
    private final ReloadableRefererService refererService;
    private final Map<String, List<String>> groupPatterns;
    private final Map<String, List<String>> groupExcludes;
    private final List<String> securityGroupNames;
    private final String categoryCaseExpr;
    private final String uriStemExclusionClause;
    private final List<String> extensionArgs;
    private final List<String> selfExclusionPatterns;
    private final String selfExclusionClause;

    public DashboardService(JdbcTemplate jdbc, EdgeLocationResolver edgeLocationResolver,
                            UriStemFilterProperties uriStemFilterProperties,
                            RefererFilterProperties refererFilterProperties,
                            ReloadableRefererService refererService,
                            UriStemGroupProperties uriStemGroupProperties) {
        this.jdbc = jdbc;
        this.edgeLocationResolver = edgeLocationResolver;
        List<String> excludedExtensions = uriStemFilterProperties.excludedExtensions();
        List<String> selfReferers = refererFilterProperties.selfReferers();
        this.refererService = refererService;
        this.groupPatterns = uriStemGroupProperties.groups().stream()
                .collect(Collectors.toMap(
                        UriStemGroupProperties.Group::name,
                        UriStemGroupProperties.Group::patterns));
        this.groupExcludes = uriStemGroupProperties.groups().stream()
                .collect(Collectors.toMap(
                        UriStemGroupProperties.Group::name,
                        UriStemGroupProperties.Group::excludes));
        this.securityGroupNames = uriStemGroupProperties.groups().stream()
                .filter(UriStemGroupProperties.Group::security)
                .map(UriStemGroupProperties.Group::name)
                .toList();
        this.categoryCaseExpr = CATEGORY_CASE_EXPR_TEMPLATE.formatted(FEED_URI_LIST, securityUriStemWhenClause(),
                RESULT_TYPE_HIT_OR_MISS,
                HUMAN_EVIDENCE_SVG_PREDICATE, RESULT_TYPE_HIT_OR_MISS);
        this.sqlUriByResultType = uriByResultTypeSql(uriStemGroupProperties.groups());
        this.securitySections = uriStemGroupProperties.securitySections();
        List<UriStemGroupProperties.Group> asnGroups = new ArrayList<>(securitySections);
        uriStemGroupProperties.groups().stream().filter(g -> !g.security()).forEach(asnGroups::add);
        this.sqlAsnUriByResultType = uriByResultTypeSql(asnGroups);
        this.uriStemExclusionClause = excludedExtensions.stream()
                .map(_ -> URI_STEM_EXCLUSION_PREDICATE)
                .collect(Collectors.joining(AND_SEPARATOR));
        this.extensionArgs = excludedExtensions.stream()
                .map(ext -> "%." + ext.replaceFirst("^\\.", ""))
                .toList();
        List<String> selfPatterns = selfReferers.stream()
                .flatMap(prefix -> buildSelfExclusionPatterns(prefix).stream())
                .toList();
        this.selfExclusionPatterns = selfPatterns;
        this.selfExclusionClause = selfPatterns.stream()
                .map(_ -> "referer NOT LIKE ?")
                .collect(Collectors.joining(AND_SEPARATOR));
    }

    private static String uriByResultTypeSql(List<UriStemGroupProperties.Group> groups) {
        return "SELECT \n" +
                buildUriStemNameCase(groups) +
                RESULT_TYPE_SUMS + "\n" +
                "FROM cloudfront_logs\n" +
                "WHERE timestamp BETWEEN ? AND ?\n";
    }

    private static String buildUriStemNameCase(List<UriStemGroupProperties.Group> groups) {
        StringBuilder sb = new StringBuilder("CASE\n");
        for (var g : groups) {
            for (String pattern : g.patterns()) {
                sb.append("    WHEN LOWER(uri_stem) LIKE LOWER('").append(pattern).append("')")
                  .append(excludeSql(g.excludes())).append(" THEN '")
                  .append(g.name()).append("'\n");
            }
        }
        sb.append("    ELSE uri_stem\nEND as name,\n");
        return sb.toString();
    }

    private static String excludeSql(List<String> excludes) {
        return excludes.stream()
                .map(e -> " AND LOWER(uri_stem) NOT LIKE LOWER('" + e + "')")
                .collect(Collectors.joining());
    }

    // The (client_ip, user_agent) → traffic-category CTE shared by every query that labels pairs
    // (topAsnsByResultType, countryStats, humanTrafficByUserAgent, trafficCategories,
    // coverUserAgentTable). innerFilter is the extra WHERE line inside the CTE when one is needed
    // (trafficCategories' additionalFilter); pass "" otherwise.
    private String pairClassCte(String innerFilter) {
        return """
                WITH pair_class AS (
                    SELECT client_ip, user_agent,
                        %s AS category
                    FROM cloudfront_logs
                    WHERE timestamp BETWEEN ? AND ?
                    %s
                    GROUP BY client_ip, user_agent
                )
                """.formatted(categoryCaseExpr, innerFilter);
    }

    private Map.Entry<String, List<Object>> uriStemPredicate(String urlName) {
        List<String> patterns = groupPatterns.get(urlName);
        if (patterns != null) {
            List<String> excludes = groupExcludes.get(urlName);
            String pred = patterns.stream()
                    .map(_ -> "LOWER(uri_stem) LIKE LOWER(?)")
                    .collect(Collectors.joining(" OR ", "(", ")"))
                    + excludes.stream().map(_ -> " AND LOWER(uri_stem) NOT LIKE LOWER(?)").collect(Collectors.joining());
            List<Object> params = new ArrayList<>(patterns);
            params.addAll(excludes);
            return Map.entry(pred, params);
        }
        return Map.entry("uri_stem = ?", List.of(urlName));
    }

    // Inline (not parameterized) predicate, for embedding into CATEGORY_CASE_EXPR_TEMPLATE
    // alongside other literal patterns (FEED_URI_LIST) — same trusted-config style as buildUriStemNameCase().
    private String securityUriStemWhenClause() {
        return securityGroupNames.stream()
                .flatMap(name -> groupPatterns.get(name).stream()
                        .map(pattern -> "(LOWER(uri_stem) LIKE LOWER('" + pattern + "')"
                                + excludeSql(groupExcludes.get(name)) + ")"))
                .collect(Collectors.joining(" OR "));
    }

    private static String andClause(String clause) {
        return clause.isEmpty() ? "" : SQL_AND_INDENT + clause + "\n";
    }

    private static String resolveCountryDisplay(String iso, String blankFallback) {
        if (iso == null || iso.isBlank()) return blankFallback;
        String display = Locale.of("", iso).getDisplayCountry(Locale.ENGLISH);
        return (display != null && !display.isBlank()) ? display : iso;
    }

    private static String resolveCountryLabel(String iso) {
        return resolveCountryDisplay(iso, iso);
    }

    private static String resolveCountryDisplayOrNull(String iso) {
        return resolveCountryDisplay(iso, null);
    }


    public List<NameCount> uaGroupCounts(Instant from, Instant to) {
        String sql = "SELECT s.ua_group AS name, COUNT(*) AS count\n" +
                     "FROM cloudfront_logs c\n" +
                     UA_GROUP_JOIN + "\n" +
                     "WHERE c.timestamp BETWEEN ? AND ?\n" +
                     "  AND c." + RESULT_TYPE_HIT_OR_MISS + "\n" +
                     andClause(NOT_FEDIVERSE_PING) +
                     "GROUP BY s.ua_group\n" +
                     "ORDER BY count DESC";
        return jdbc.query(sql, NAME_COUNT_MAPPER, TimestampFormat.sqlValue(from), TimestampFormat.sqlValue(to));
    }

    public List<NameResultTypeCount> topSearchBots(Instant from, Instant to, int limit) {
        return topBots("'" + SEARCH_BOTS_GROUP + "'", from, to, limit);
    }

    public List<NameResultTypeCount> topAiBots(Instant from, Instant to, int limit) {
        return topBots("'AI Bots'", from, to, limit);
    }

    public List<NameResultTypeCount> topOtherBots(Instant from, Instant to, int limit) {
        return topBots("'Other Bots'", from, to, limit);
    }

    private List<NameResultTypeCount> topBots(String uaGroupsSqlList, Instant from, Instant to, int limit) {
        String sql = "SELECT s.ua_label as name,\n" + RESULT_TYPE_SUMS + "\n" +
                "FROM cloudfront_logs c\n" +
                UA_GROUP_JOIN + "\n" +
                "WHERE c.timestamp BETWEEN ? AND ?\n" +
                "  AND s.ua_group IN (" + uaGroupsSqlList + ")\n" +
                "  AND c.uri_stem != '/robots.txt'\n" +
                "GROUP BY s.ua_label\n" +
                ResultTypeSql.ORDER_BY_TOTAL_DESC +
                LIMIT_PARAM;
        return jdbc.query(sql, NAME_RESULT_TYPE_COUNT_MAPPER, TimestampFormat.sqlValue(from), TimestampFormat.sqlValue(to), limit);
    }

    // Blocked Hosted Applications page: "Blocked Feed Readers" (UAs that only ever requested feeds)
    // and "Blocked Fediverse" (UAs that only ever requested pages — the home page or a post, URIs
    // ending in "/" — the pings Fediverse link-preview bots send; noisy by design).
    public List<BlockedUserAgent> blockedFeedReaders(Instant from, Instant to, int limit) {
        return blockedUserAgents("c.uri_stem IN (" + FEED_URI_LIST + ")", "", from, to, limit);
    }

    public List<BlockedUserAgent> blockedFediverseApps(Instant from, Instant to, int limit) {
        return blockedUserAgents("c.uri_stem LIKE '%/'", NOT_BROWSER_LOOKALIKE, from, to, limit);
    }

    // A raw user agent qualifies when, within the range, every one of its requests matched
    // `listUriPredicate` and at least one of those was answered by the blocking function (Filtered)
    // from an ASN classified hosting or business in asn_info — an app answering from a VPS/cloud range
    // rather than a home ISP is one a human runs on rented infrastructure, worth reviewing for the
    // allowlist (names must be downloaded once on the ASN page; only logs since 2026-11-11 carry the
    // asn field). An app that also fetched another path is following links like any visitor — a single
    // off-list URI demotes it out of the list (scrapers read every content path too). The per-UA "ever touched an off-list URI" flag is aggregated over one pass of the range
    // rather than a correlated NOT EXISTS per candidate row (the probe re-scans the whole row set of
    // the UA for every blocked row: ~10s vs ~0.2s on 250k rows). The ASN check is an EXISTS evaluated
    // only on list/Filtered rows (CASE short-circuits), and MAX(ua_name) keeps a raw UA that was
    // reclassified mid-history in a single group — the grouping key is the raw user_agent, matching
    // the demotion rule.
    // Hosted apps (scrapers, proxies) that send a stock browser UA (Chrome, Edge, Firefox, Safari,
    // desktop or mobile, any version). Real browsers never put a URL in their UA, while Fediverse
    // software and declared bots do ("+https://..."), so "Mozilla/5.0 (" without "http" is a
    // browser lookalike. Excluded from "Blocked Fediverse", where they bury the real software.
    private static final String NOT_BROWSER_LOOKALIKE = """
            AND NOT (COALESCE(user_agent, '') GLOB 'Mozilla/5.0 (*'
                     AND COALESCE(user_agent, '') NOT LIKE '%http%')
            """;

    private List<BlockedUserAgent> blockedUserAgents(String listUriPredicate, String extraHaving, Instant from, Instant to, int limit) {
        String sql = """
                SELECT COALESCE(user_agent, MAX(ua_name)) AS user_agent, SUM(blocked) AS count
                FROM (
                    SELECT c.user_agent, c.ua_name,
                           CASE WHEN c.edge_response_result_type IN (%1$s) AND %2$s
                                AND EXISTS (SELECT 1 FROM asn_info i
                                            WHERE i.asn = c.asn AND i.category IN ('hosting','business'))
                                THEN 1 ELSE 0 END AS blocked,
                           CASE WHEN NOT (%2$s) THEN 1 ELSE 0 END AS other_uri
                    FROM cloudfront_logs c
                    WHERE c.timestamp BETWEEN ? AND ?
                )
                GROUP BY user_agent
                HAVING SUM(other_uri) = 0 AND SUM(blocked) > 0 %3$s
                ORDER BY count DESC
                """.formatted(ResultTypeSql.FUNCTION_TYPE_LIST, listUriPredicate, extraHaving) + LIMIT_PARAM;
        return jdbc.query(sql,
                (rs, _) -> new BlockedUserAgent(rs.getString(COL_USER_AGENT), rs.getLong(COUNT_FIELD)),
                TimestampFormat.sqlValue(from), TimestampFormat.sqlValue(to), limit);
    }

    private List<NameResultTypeCount> uaResultTypesByFilter(String additionalFilter, List<Object> extraArgs,
                                                              Instant from, Instant to, int limit) {
        String sql = SQL_SELECT_UA_NAME + RESULT_TYPE_SUMS + "\n" +
                "FROM cloudfront_logs\n" +
                "WHERE timestamp BETWEEN ? AND ?\n" +
                andClause(additionalFilter) +
                GROUP_BY_UA_NAME +
                ResultTypeSql.ORDER_BY_TOTAL_DESC +
                LIMIT_PARAM;
        var args = new ArrayList<>();
        args.add(TimestampFormat.sqlValue(from));
        args.add(TimestampFormat.sqlValue(to));
        args.addAll(extraArgs);
        args.add(limit);
        return jdbc.query(sql, NAME_RESULT_TYPE_COUNT_MAPPER, args.toArray());
    }

    // ASNs only exist on rows fetched from logs that carry the `asn` field (NULL before) — see 025-add-asn.
    public List<AsnResultTypeCount> topAsnsByResultType(Instant from, Instant to) {
        String sql = pairClassCte("") +
                SQL_SELECT_ASN + ResultTypeSql.resultTypeSums("c") + ",\n" +
                "       SUM(CASE WHEN pc.category = 'Probable human' AND c.edge_response_result_type IN (" + HIT_OR_MISS_TYPE_LIST + ") THEN 1 ELSE 0 END) AS human,\n" +
                "       SUM(CASE WHEN c.uri_stem IN (" + FEED_URI_LIST + ") AND c.edge_response_result_type IN (" + HIT_OR_MISS_TYPE_LIST + ") THEN 1 ELSE 0 END) AS feeds\n" +
                "FROM cloudfront_logs c\n" +
                "JOIN pair_class pc ON c.client_ip = pc.client_ip AND c.user_agent = pc.user_agent\n" +
                SQL_JOIN_ASN_INFO +
                "WHERE c.timestamp BETWEEN ? AND ?\n" +
                "  AND c.asn IS NOT NULL\n" +
                "GROUP BY c.asn\n" +
                ResultTypeSql.ORDER_BY_TOTAL_DESC;
        String fromSql = TimestampFormat.sqlValue(from);
        String toSql = TimestampFormat.sqlValue(to);
        return jdbc.query(sql, (rs, _) -> new AsnResultTypeCount(rs.getString("asn"),
                rs.getString("name"), rs.getString(COL_CATEGORY),
                rs.getLong("hit"), rs.getLong("miss"), rs.getLong(FIELD_FUNCTION), rs.getLong(FIELD_ERROR),
                rs.getLong(FIELD_HUMAN), rs.getLong(FIELD_FEEDS)), fromSql, toSql, fromSql, toSql);
    }

    // "AS24940 - Hetzner Online GmbH - hosting"; parts without a downloaded asn_info row are left out.
    public String asnTitle(String asn) {
        var parts = new ArrayList<String>();
        parts.add("AS" + asn);
        jdbc.query("SELECT name, category FROM asn_info WHERE asn = ?", rs -> {
            for (String col : List.of("name", COL_CATEGORY)) {
                String v = rs.getString(col);
                if (v != null && !v.isBlank()) {
                    parts.add(v);
                }
            }
        }, asn);
        return String.join(" - ", parts);
    }

    public List<NameResultTypeCount> asnTopUserAgentsByResultType(String asn, Instant from, Instant to, int limit) {
        return uaResultTypesByFilter(ASN_FILTER, List.of(asn), from, to, limit);
    }

    public List<NameResultTypeCount> asnUrlsByResultType(String asn, Instant from, Instant to, int limit) {
        return urlsByResultType(sqlAsnUriByResultType, ASN_FILTER,
                List.of(TimestampFormat.sqlValue(from), TimestampFormat.sqlValue(to), asn), limit);
    }

    // "Scans" = security-pattern requests that the CloudFront function answered itself.
    private String asnSecurityScanFilter() {
        return ASN_FILTER + " AND edge_response_result_type IN (" + ResultTypeSql.FUNCTION_TYPE_LIST + ")"
                + " AND (" + securityUriStemWhenClause() + ")";
    }

    public boolean hasAsnSecurityScans(String asn, Instant from, Instant to) {
        if (securitySections.isEmpty()) {
            return false;
        }
        Boolean found = jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM cloudfront_logs WHERE timestamp BETWEEN ? AND ? AND "
                        + asnSecurityScanFilter() + ")",
                Boolean.class, TimestampFormat.sqlValue(from), TimestampFormat.sqlValue(to), asn);
        return Boolean.TRUE.equals(found);
    }

    // Columns: name (report section), timestamp, method, uri_stem, client_ip. Args: from, to, asn.
    String asnSecurityScanSql() {
        return "SELECT " + buildUriStemNameCase(securitySections)
                + " timestamp, method, uri_stem, client_ip\n"
                + "FROM cloudfront_logs\n"
                + "WHERE timestamp BETWEEN ? AND ? AND " + asnSecurityScanFilter() + "\n"
                + "ORDER BY timestamp, id";
    }

    List<String> securitySectionNames() {
        return securitySections.stream().map(UriStemGroupProperties.Group::name).toList();
    }

    public List<DailyResultTypeCount> asnRequestsPerDay(String asn, Instant from, Instant to) {
        return queryDailyByResultType(SQL_DAILY_SELECT + "  AND asn = ?\n" + SQL_DAILY_GROUP_ORDER,
                TimestampFormat.sqlValue(from), TimestampFormat.sqlValue(to), asn);
    }

    // Fediverse pings excluded here only (NOT_FEDIVERSE_PING) — the drill-downs keep the raw rows.
    public List<NameResultTypeCount> topUserAgentsByResultType(Instant from, Instant to, int limit) {
        return uaResultTypesByFilter(NOT_FEDIVERSE_PING, List.of(), from, to, limit);
    }

    // Same aggregation, scoped to qualifying "Human" page requests — see HUMAN_PAGE_FILTER.
    public List<NameResultTypeCount> humanTopUserAgentsByResultType(Instant from, Instant to, int limit) {
        return uaResultTypesByFilter(HUMAN_PAGE_FILTER, List.of(), from, to, limit);
    }

    private List<CountryResultTypeCount> countryResultTypesByFilter(String additionalFilter, List<Object> extraArgs,
                                                                      Instant from, Instant to, int limit) {
        String sql = SQL_SELECT_COUNTRY + RESULT_TYPE_SUMS + "\n" +
                "FROM cloudfront_logs\n" +
                "WHERE timestamp BETWEEN ? AND ?\n" +
                "  AND country IS NOT NULL\n" +
                andClause(additionalFilter) +
                "GROUP BY country\n" +
                ResultTypeSql.ORDER_BY_TOTAL_DESC +
                LIMIT_PARAM;
        var args = new ArrayList<>();
        args.add(TimestampFormat.sqlValue(from));
        args.add(TimestampFormat.sqlValue(to));
        args.addAll(extraArgs);
        args.add(limit);
        return jdbc.query(sql, COUNTRY_RESULT_TYPE_COUNT_MAPPER, args.toArray());
    }

    // All countries with result-type counts and the "Probable human" request share (see trafficCategories()).
    public List<CountryStats> countryStats(Instant from, Instant to) {
        String sql = pairClassCte("") + """
                SELECT c.country AS code,
                       %s,
                       SUM(CASE WHEN pc.category = 'Probable human' AND c.uri_stem NOT LIKE '%%.webp' AND c.edge_response_result_type IN (%s) THEN 1 ELSE 0 END) AS human,
                       SUM(CASE WHEN c.uri_stem NOT LIKE '%%.webp' AND c.edge_response_result_type IN (%s) THEN 1 ELSE 0 END) AS non_webp,
                       SUM(CASE WHEN c.ua_name = '%s' AND c.uri_stem NOT IN (%s) AND c.edge_response_result_type IN (%s) THEN 1 ELSE 0 END) AS fediverse,
                       SUM(CASE WHEN c.ua_name IN (SELECT ua_label FROM static_ua WHERE ua_group = '%s') AND c.edge_response_result_type IN (%s) THEN 1 ELSE 0 END) AS search_bots,
                       SUM(CASE WHEN c.uri_stem IN (%s) AND c.edge_response_result_type IN (%s) THEN 1 ELSE 0 END) AS feeds
                FROM cloudfront_logs c
                JOIN pair_class pc ON c.client_ip = pc.client_ip AND c.user_agent = pc.user_agent
                WHERE c.timestamp BETWEEN ? AND ?
                  AND c.country IS NOT NULL
                GROUP BY c.country
                ORDER BY (hit + miss + function + error) DESC
                """.formatted(ResultTypeSql.resultTypeSums("c"), HIT_OR_MISS_TYPE_LIST, HIT_OR_MISS_TYPE_LIST,
                        FEDIVERSE_LABEL, FEDIVERSE_PING_PATHS, HIT_OR_MISS_TYPE_LIST,
                        SEARCH_BOTS_GROUP, HIT_OR_MISS_TYPE_LIST,
                        FEED_URI_LIST, HIT_OR_MISS_TYPE_LIST);
        String fromSql = TimestampFormat.sqlValue(from);
        String toSql = TimestampFormat.sqlValue(to);
        return jdbc.query(sql, (rs, _) -> {
            String iso = rs.getString("code");
            return new CountryStats(iso, resolveCountryLabel(iso),
                    rs.getLong("hit"), rs.getLong("miss"), rs.getLong(FIELD_FUNCTION), rs.getLong(FIELD_ERROR),
                    rs.getLong(FIELD_HUMAN), rs.getLong("non_webp"), rs.getLong("fediverse"), rs.getLong("search_bots"),
                    rs.getLong(FIELD_FEEDS));
        }, fromSql, toSql, fromSql, toSql);
    }

    public List<CountryResultTypeCount> topCountriesByResultType(Instant from, Instant to, int limit) {
        return countryResultTypesByFilter("", List.of(), from, to, limit);
    }

    // Same aggregation, scoped to qualifying "Human" page requests — see HUMAN_PAGE_FILTER.
    public List<CountryResultTypeCount> humanTopCountriesByResultType(Instant from, Instant to, int limit) {
        return countryResultTypesByFilter(HUMAN_PAGE_FILTER, List.of(), from, to, limit);
    }

    public List<NameResultTypeCount> countryTopUserAgentsByResultType(String countryCode, Instant from, Instant to, int limit) {
        return uaResultTypesByFilter(COUNTRY_FILTER, List.of(countryCode), from, to, limit);
    }

    public List<NameCount> countryResultTypes(String countryCode, Instant from, Instant to) {
        return queryResultTypesByFilter(COUNTRY_FILTER, countryCode, from, to);
    }

    public List<NameResultTypeCount> countryUrlsByResultType(String countryCode, Instant from, Instant to, int limit) {
        return urlsByResultType(COUNTRY_FILTER, List.of(TimestampFormat.sqlValue(from), TimestampFormat.sqlValue(to), countryCode), limit);
    }

    public List<DailyResultTypeCount> countryRequestsPerDay(String countryCode, Instant from, Instant to) {
        return queryDailyByResultType(SQL_DAILY_SELECT + "  AND country = ?\n" + SQL_DAILY_GROUP_ORDER,
                TimestampFormat.sqlValue(from), TimestampFormat.sqlValue(to), countryCode);
    }

    // Fediverse pings excluded here only (NOT_FEDIVERSE_PING); (.png paths are already dropped
    // by the extension filter.)
    public List<NameResultTypeCount> topUrlsByResultType(Instant from, Instant to, int limit) {
        return urlsByResultType(NOT_FEDIVERSE_PING,
                List.of(TimestampFormat.sqlValue(from), TimestampFormat.sqlValue(to)), limit);
    }

    // Same aggregation, scoped to qualifying "Human" page requests — see HUMAN_PAGE_FILTER.
    public List<NameResultTypeCount> humanTopUrlsByResultType(Instant from, Instant to, int limit) {
        return urlsByResultType(HUMAN_PAGE_FILTER, List.of(TimestampFormat.sqlValue(from), TimestampFormat.sqlValue(to)), limit);
    }

    private List<NameResultTypeCount> urlsByResultType(String additionalFilter, List<Object> baseArgs, int limit) {
        return urlsByResultType(sqlUriByResultType, additionalFilter, baseArgs, limit);
    }

    private List<NameResultTypeCount> urlsByResultType(String selectSql, String additionalFilter,
                                                       List<Object> baseArgs, int limit) {
        String sql = selectSql
                + andClause(additionalFilter)
                + andClause(uriStemExclusionClause)
                + SQL_URI_RESULT_TYPE_GROUP_ORDER;

        var args = new ArrayList<>(baseArgs);
        args.addAll(extensionArgs);
        args.add(limit);

        return jdbc.query(sql, NAME_RESULT_TYPE_COUNT_MAPPER, args.toArray());
    }

    public List<NameCount> topEdgeLocations(Instant from, Instant to, int limit) {
        return jdbc.query("""
                SELECT edge_location_iata as iata, COUNT(*) as count
                FROM cloudfront_logs
                WHERE timestamp BETWEEN ? AND ?
                  AND edge_location_iata IS NOT NULL
                GROUP BY edge_location_iata
                ORDER BY count DESC
                LIMIT ?
                """,
                (rs, _) -> new NameCount(edgeLocationResolver.resolveDisplay(rs.getString("iata")), rs.getLong(COUNT_FIELD)),
                TimestampFormat.sqlValue(from), TimestampFormat.sqlValue(to), limit);
    }

    public List<NameCount> platformCounts(Instant from, Instant to) {
        String sql = """
                SELECT CASE
                    WHEN user_agent LIKE '%iPhone%' OR user_agent LIKE '%iPad%' OR user_agent LIKE '%iPod%' THEN 'iOS'
                    WHEN user_agent LIKE '%Android%' THEN 'Android'
                    WHEN user_agent LIKE '%Windows%' THEN 'Windows'
                    WHEN user_agent LIKE '%Macintosh%' OR user_agent LIKE '%Mac OS X%' THEN 'Mac'
                    WHEN user_agent LIKE '%Linux%' THEN 'Linux'
                    ELSE 'Other'
                END as name,
                COUNT(*) as count
                FROM cloudfront_logs
                WHERE timestamp BETWEEN ? AND ?
                  AND\s""" + RESULT_TYPE_HIT_OR_MISS + """

                GROUP BY name
                ORDER BY count DESC
                """;
        return jdbc.query(sql, NAME_COUNT_MAPPER, TimestampFormat.sqlValue(from), TimestampFormat.sqlValue(to));
    }

    public List<NameCount> topReferers(Instant from, Instant to, int limit) {
        return topReferersByFilter("", List.of(), from, to, limit);
    }

    // Same referer aggregation, scoped to qualifying "Human" page requests — see HUMAN_PAGE_FILTER.
    public List<NameCount> humanTopReferers(Instant from, Instant to, int limit) {
        return topReferersByFilter(HUMAN_PAGE_FILTER, List.of(), from, to, limit);
    }

    private List<NameCount> topReferersByFilter(String additionalFilter, List<Object> extraArgs,
                                                 Instant from, Instant to, int limit) {
        String sql = "SELECT referer as name, COUNT(*) as count\n" +
                "FROM cloudfront_logs\n" +
                "WHERE timestamp BETWEEN ? AND ?\n" +
                "  AND referer IS NOT NULL\n" +
                SQL_AND_INDENT + RESULT_TYPE_HIT_OR_MISS + "\n" +
                andClause(selfExclusionClause) +
                andClause(additionalFilter) +
                "GROUP BY referer\n" +
                "ORDER BY count DESC\n";

        var args = new ArrayList<>();
        args.add(TimestampFormat.sqlValue(from));
        args.add(TimestampFormat.sqlValue(to));
        args.addAll(selfExclusionPatterns);
        args.addAll(extraArgs);

        List<NameCount> raw = jdbc.query(sql, NAME_COUNT_MAPPER, args.toArray());

        return raw.stream()
                .map(entry -> Map.<String, Long>entry(normalizeReferer(entry.name()), entry.count()))
                .filter(pair -> pair.getKey() != null)
                .collect(Collectors.groupingBy(
                        Map.Entry<String, Long>::getKey,
                        Collectors.summingLong(Map.Entry<String, Long>::getValue)))
                .entrySet().stream()
                .map(e -> new NameCount(e.getKey(), e.getValue().longValue()))
                .sorted(Comparator.comparingLong(NameCount::count).reversed())
                .limit(limit)
                .toList();
    }

    private static List<String> buildSelfExclusionPatterns(String configuredReferer) {
        String stripped = configuredReferer.endsWith("/")
                ? configuredReferer.substring(0, configuredReferer.length() - 1)
                : configuredReferer;
        List<String> patterns = new ArrayList<>();
        patterns.add(stripped + "%");
        try {
            String host = URI.create(configuredReferer).getHost();
            if (host != null) patterns.add(host + "%");
        } catch (IllegalArgumentException _) {
            // malformed URI — skip bare-domain pattern
        }
        return patterns;
    }

    private String normalizeReferer(String referer) {
        try {
            URI uri = URI.create(referer);
            String host = uri.getHost();
            if (host == null) {
                // schemeless referer (e.g. "www.google.com/path") — prepend scheme to parse host
                host = URI.create("https://" + referer).getHost();
            }
            if (host == null) return null;
            String h = host.startsWith("www.") ? host.substring(4) : host;
            for (RefererRule rule : refererService.getRules()) {
                if ((rule.domain() != null && h.equals(rule.domain()))
                        || (rule.domainStartsWith() != null && h.startsWith(rule.domainStartsWith()))
                        || (rule.domainEndsWith() != null && h.endsWith(rule.domainEndsWith()))) {
                    return rule.label();
                }
            }
            return h;
        } catch (IllegalArgumentException _) {
            // malformed URI — filter out
        }
        return null;
    }

    private List<NameResultTypeCount> rawUserAgentsByFilter(String filterClause, Object filterArg, Instant from, Instant to) {
        return jdbc.query("SELECT user_agent as name,\n" + RESULT_TYPE_SUMS + "\n" +
                "FROM cloudfront_logs\n" +
                "WHERE timestamp BETWEEN ? AND ?\n" +
                SQL_AND_INDENT + filterClause + "\n" +
                "GROUP BY user_agent\n" +
                ResultTypeSql.ORDER_BY_TOTAL_DESC,
                NAME_RESULT_TYPE_COUNT_MAPPER,
                TimestampFormat.sqlValue(from), TimestampFormat.sqlValue(to), filterArg);
    }

    public List<NameResultTypeCount> uaRawUserAgents(String uaName, Instant from, Instant to) {
        return rawUserAgentsByFilter(UA_NAME_FILTER, uaName, from, to);
    }

    // Served traffic only (Hit/Miss) — Filtered and Error rows are what a bot or a WAF rule produces,
    // not a browser visit, and would drown the four browsers in scanner noise.
    private static final String BROWSER_TRAFFIC_FILTER =
            SQL_AND_INDENT + BROWSER_UA_FILTER + "\n" + SQL_AND_INDENT + RESULT_TYPE_HIT_OR_MISS + "\n";

    // One row per (day, browser), every OS variant collapsed to its browser — feeds both charts on
    // the Browsers page: the stacked bar directly, the pie as the per-browser sums of these rows.
    // Days on which a browser served nothing are simply absent; the chart fills them with 0.
    public List<DailyNameCount> browserRequestsPerDay(Instant from, Instant to) {
        String sql = "SELECT date(timestamp) as day, " + BROWSER_NAME_EXPR + " as name, COUNT(*) as count\n" +
                "FROM cloudfront_logs\n" +
                "WHERE timestamp BETWEEN ? AND ?\n" +
                BROWSER_TRAFFIC_FILTER +
                "GROUP BY day, name\n" +
                "ORDER BY day\n";
        return jdbc.query(sql, DAILY_NAME_COUNT_MAPPER, TimestampFormat.sqlValue(from), TimestampFormat.sqlValue(to));
    }

    // Same served browser traffic split in two by DEVICE_TYPE_EXPR. A second scan of the same
    // window on purpose: the daily rows collapse the OS away, so the split is not derivable from
    // them client-side. Feeds the Mobile/Desktop pie.
    public List<NameCount> browserRequestsByDeviceType(Instant from, Instant to) {
        String sql = "SELECT " + DEVICE_TYPE_EXPR + " as name, COUNT(*) as count\n" +
                "FROM cloudfront_logs\n" +
                "WHERE timestamp BETWEEN ? AND ?\n" +
                BROWSER_TRAFFIC_FILTER +
                "GROUP BY name\n" +
                "ORDER BY count DESC\n";
        return jdbc.query(sql, NAME_COUNT_MAPPER, TimestampFormat.sqlValue(from), TimestampFormat.sqlValue(to));
    }

    // Per raw user_agent string, proportion of requests whose (client_ip, user_agent) pair
    // classifies as "Probable human" — same categoryCaseExpr used by humanTrafficStats()/trafficCategories(),
    // just grouped per user_agent instead of aggregated to one total.
    private List<NameHumanTrafficStats> humanTrafficByUserAgent(String filterClause, Object filterArg, Instant from, Instant to) {
        String sql = pairClassCte("") + """
                SELECT c.user_agent AS name,
                       SUM(CASE WHEN pc.category = 'Probable human' THEN 1 ELSE 0 END) AS human,
                       COUNT(*) AS total
                FROM cloudfront_logs c
                JOIN pair_class pc ON c.client_ip = pc.client_ip AND c.user_agent = pc.user_agent
                WHERE c.timestamp BETWEEN ? AND ?
                  AND c.%s
                GROUP BY c.user_agent
                """.formatted(filterClause);
        String fromSql = TimestampFormat.sqlValue(from);
        String toSql = TimestampFormat.sqlValue(to);
        return jdbc.query(sql,
                (rs, _) -> new NameHumanTrafficStats(rs.getString("name"), rs.getLong(FIELD_HUMAN), rs.getLong("total")),
                fromSql, toSql, fromSql, toSql, filterArg);
    }

    public List<NameHumanTrafficStats> uaHumanTrafficByUserAgent(String uaName, Instant from, Instant to) {
        return humanTrafficByUserAgent(UA_NAME_FILTER, uaName, from, to);
    }

    public List<NameCount> uaResultTypes(String uaName, Instant from, Instant to) {
        return queryResultTypesByFilter(UA_NAME_FILTER, uaName, from, to);
    }

    private List<NameCount> countriesByFilter(String filterClause, Object filterArg, Instant from, Instant to) {
        return jdbc.query("SELECT country as name, COUNT(*) as count\n" +
                "FROM cloudfront_logs\n" +
                "WHERE timestamp BETWEEN ? AND ?\n" +
                SQL_AND_INDENT + filterClause + "\n" +
                "GROUP BY country\n" +
                "ORDER BY count DESC\n" +
                "LIMIT " + UA_COUNTRIES_LIMIT + "\n",
                (rs, _) -> new NameCount(resolveCountryLabel(rs.getString("name")), rs.getLong(COUNT_FIELD)),
                TimestampFormat.sqlValue(from), TimestampFormat.sqlValue(to), filterArg);
    }

    public List<NameCount> uaCountries(String uaName, Instant from, Instant to) {
        return countriesByFilter(UA_NAME_FILTER, uaName, from, to);
    }

    public List<NameResultTypeCount> uaUrlsByResultType(String uaName, Instant from, Instant to, int limit) {
        return urlsByResultType(UA_NAME_FILTER, List.of(TimestampFormat.sqlValue(from), TimestampFormat.sqlValue(to), uaName), limit);
    }

    private List<DailyResultTypeCount> requestsPerDayByFilter(String filterClause, Object filterArg, Instant from, Instant to) {
        return queryDailyByResultType(SQL_DAILY_SELECT + SQL_AND_INDENT + filterClause + "\n" + SQL_DAILY_GROUP_ORDER,
                TimestampFormat.sqlValue(from), TimestampFormat.sqlValue(to), filterArg);
    }

    public List<DailyResultTypeCount> uaRequestsPerDay(String uaName, Instant from, Instant to) {
        return requestsPerDayByFilter(UA_NAME_FILTER, uaName, from, to);
    }

    public List<DailyResultTypeCount> requestsPerDay(Instant from, Instant to) {
        String sql = SQL_DAILY_SELECT + SQL_DAILY_GROUP_ORDER;
        return queryDailyByResultType(sql, TimestampFormat.sqlValue(from), TimestampFormat.sqlValue(to));
    }

    // Same aggregation, scoped to qualifying "Human" page requests — see HUMAN_PAGE_FILTER.
    public List<DailyResultTypeCount> humanRequestsPerDay(Instant from, Instant to) {
        String sql = SQL_DAILY_SELECT + andClause(HUMAN_PAGE_FILTER) + SQL_DAILY_GROUP_ORDER;
        return queryDailyByResultType(sql, TimestampFormat.sqlValue(from), TimestampFormat.sqlValue(to));
    }

    // Distinct humans = distinct (client_ip, user_agent) pairs among qualifying "Human" page requests.
    public long humanCount(Instant from, Instant to) {
        String sql = "SELECT COUNT(*) FROM (SELECT DISTINCT client_ip, user_agent FROM cloudfront_logs\n" +
                "WHERE timestamp BETWEEN ? AND ?\n" +
                andClause(HUMAN_PAGE_FILTER) + ")";
        Long count = jdbc.queryForObject(sql, Long.class, TimestampFormat.sqlValue(from), TimestampFormat.sqlValue(to));
        return count == null ? 0 : count;
    }

    // Individual qualifying "Human" page requests (see HUMAN_PAGE_FILTER) whose user agent
    // UserAgentClassifier fell through to "Unknown" — surfaced on the Human page so an operator
    // can see which raw UA strings are behind that bucket.
    public List<UnknownUaRequest> unknownUaRequests(Instant from, Instant to, int limit) {
        String sql = "SELECT timestamp, user_agent, uri_stem,\n" + ResultTypeSql.resultTypeFlags("") + "\n" +
                "FROM cloudfront_logs\n" +
                "WHERE timestamp BETWEEN ? AND ?\n" +
                "  AND ua_name = 'Unknown'\n" +
                andClause(HUMAN_PAGE_FILTER) +
                "ORDER BY timestamp DESC\n" +
                LIMIT_PARAM;
        return jdbc.query(sql, UNKNOWN_UA_REQUEST_MAPPER, TimestampFormat.sqlValue(from), TimestampFormat.sqlValue(to), limit);
    }

    private List<DailyResultTypeCount> queryDailyByResultType(String sql, Object... args) {
        return jdbc.query(sql, DAILY_RESULT_TYPE_COUNT_MAPPER, args);
    }

    // filterClause is always a trusted Java constant, never user input
    private List<NameCount> queryResultTypesByFilter(String filterClause, Object value, Instant from, Instant to) {
        String sql = "SELECT " + RESULT_TYPE_GROUP_EXPR + " as name, COUNT(*) as count\n"
                + "FROM cloudfront_logs\n"
                + "WHERE timestamp BETWEEN ? AND ?\n"
                + SQL_AND_INDENT + filterClause + "\n"
                + "GROUP BY name\n"
                + "ORDER BY count DESC\n";
        return jdbc.query(sql, NAME_COUNT_MAPPER, TimestampFormat.sqlValue(from), TimestampFormat.sqlValue(to), value);
    }

    public List<NameResultTypeCount> urlMatchingUriStems(String urlName, Instant from, Instant to) {
        var entry = uriStemPredicate(urlName);
        String sql = "SELECT uri_stem as name,\n" +
                RESULT_TYPE_SUMS + "\n" +
                "FROM cloudfront_logs\n" +
                "WHERE timestamp BETWEEN ? AND ?\n" +
                SQL_AND_INDENT + entry.getKey() + "\n" +
                "GROUP BY uri_stem\n" +
                ResultTypeSql.ORDER_BY_TOTAL_DESC;
        var args = new ArrayList<>();
        args.add(TimestampFormat.sqlValue(from));
        args.add(TimestampFormat.sqlValue(to));
        args.addAll(entry.getValue());
        return jdbc.query(sql, NAME_RESULT_TYPE_COUNT_MAPPER, args.toArray());
    }

    public List<CountryResultTypeCount> urlTopCountriesByResultType(String urlName, Instant from, Instant to, int limit) {
        var entry = uriStemPredicate(urlName);
        return countryResultTypesByFilter(entry.getKey(), entry.getValue(), from, to, limit);
    }

    public List<NameResultTypeCount> urlTopUserAgentsByResultType(String urlName, Instant from, Instant to, int limit) {
        var entry = uriStemPredicate(urlName);
        return uaResultTypesByFilter(entry.getKey(), entry.getValue(), from, to, limit);
    }

    public List<DailyResultTypeCount> urlRequestsPerDay(String urlName, Instant from, Instant to) {
        var entry = uriStemPredicate(urlName);
        String sql = SQL_DAILY_SELECT + SQL_AND_INDENT + entry.getKey() + "\n" + SQL_DAILY_GROUP_ORDER;
        var args = new ArrayList<>();
        args.add(TimestampFormat.sqlValue(from));
        args.add(TimestampFormat.sqlValue(to));
        args.addAll(entry.getValue());
        return queryDailyByResultType(sql, args.toArray());
    }

    public List<NameResultTypeCount> refererTopUrlsByResultType(String refererLabel, Instant from, Instant to, int limit) {
        return urlsByResultType("referer LIKE ?", List.of(TimestampFormat.sqlValue(from), TimestampFormat.sqlValue(to), "%" + refererLabel + "%"), limit);
    }

    public List<DailyResultTypeCount> refererRequestsPerDay(String refererLabel, Instant from, Instant to) {
        String sql = SQL_DAILY_SELECT +
                "  AND referer LIKE ?\n" +
                SQL_DAILY_GROUP_ORDER;
        return queryDailyByResultType(sql, TimestampFormat.sqlValue(from), TimestampFormat.sqlValue(to), "%" + refererLabel + "%");
    }

    // package-private (exercised directly by DashboardServiceIntegrationTest); additionalFilter is
    // reserved for reuse (e.g. "ua_name = ?", "country = ?") beyond the current humanTrafficStats callers.
    // excludeWebp: drop .webp requests from the outer per-request count (they're kept as
    // "Probable human" evidence in the pair_class CTE) — used for the human-traffic proportion,
    // where bulk webp asset downloads shouldn't inflate the request totals.
    List<NameResultTypeCount> trafficCategories(String additionalFilter, List<Object> extraArgs,
                                                 Instant from, Instant to, boolean excludeWebp) {
        // No outer filtering needed — we count all result types from classified pairs.
        String whereAfterRange = additionalFilter.isEmpty() ? "" : SQL_AND_INDENT + additionalFilter + "\n";
        String outerWebpExclusion = excludeWebp ? "  AND c.uri_stem NOT LIKE '%.webp'\n" : "";

        String sql = pairClassCte(whereAfterRange) + """
                SELECT pc.category AS name,
                       %s
                FROM cloudfront_logs c
                JOIN pair_class pc ON c.client_ip = pc.client_ip AND c.user_agent = pc.user_agent
                WHERE c.timestamp BETWEEN ? AND ?
                %s
                GROUP BY name
                ORDER BY CASE name
                    WHEN 'Probable human' THEN 0
                    WHEN 'Declared bots' THEN 1
                    WHEN 'Feeds' THEN 2
                    WHEN 'Security' THEN 3
                    ELSE 4 END
                """.formatted(
                ResultTypeSql.resultTypeSums("c"),
                outerWebpExclusion
        );

        String fromSql = TimestampFormat.sqlValue(from);
        String toSql = TimestampFormat.sqlValue(to);
        var args = new ArrayList<Object>(List.of(fromSql, toSql));
        args.addAll(extraArgs);
        args.addAll(List.of(fromSql, toSql));

        return jdbc.query(sql, NAME_RESULT_TYPE_COUNT_MAPPER, args.toArray());
    }

    // Reuses the "Probable human" (client_ip, user_agent) pair classification, scoped to one UA.
    public HumanTrafficStats humanTrafficStats(String ua, Instant from, Instant to) {
        List<NameResultTypeCount> categories =
                trafficCategories("user_agent = ?", List.of(ua), from, to, true);
        return toHumanTrafficStats(categories);
    }

    // Reuses the "Probable human" (client_ip, user_agent) pair classification, scoped to one country.
    public HumanTrafficStats countryHumanTrafficStats(String country, Instant from, Instant to) {
        List<NameResultTypeCount> categories =
                trafficCategories(COUNTRY_FILTER, List.of(country), from, to, true);
        return toHumanTrafficStats(categories);
    }

    // Reuses the "Probable human" (client_ip, user_agent) pair classification, scoped to one ASN.
    public HumanTrafficStats asnHumanTrafficStats(String asn, Instant from, Instant to) {
        List<NameResultTypeCount> categories =
                trafficCategories(ASN_FILTER, List.of(asn), from, to, true);
        return toHumanTrafficStats(categories);
    }

    // Same Fediverse (ping paths excluded) / search-bots / feeds definitions as countryStats() (served requests only), for one country.
    public CountryClientCounts countryClientCounts(String country, Instant from, Instant to) {
        String sql = """
                SELECT COALESCE(SUM(CASE WHEN ua_name = '%s' AND uri_stem NOT IN (%s) THEN 1 ELSE 0 END), 0) AS fediverse,
                       COALESCE(SUM(CASE WHEN ua_name IN (SELECT ua_label FROM static_ua WHERE ua_group = '%s') THEN 1 ELSE 0 END), 0) AS search_bots,
                       COALESCE(SUM(CASE WHEN uri_stem IN (%s) THEN 1 ELSE 0 END), 0) AS feeds
                FROM cloudfront_logs
                WHERE timestamp BETWEEN ? AND ?
                  AND %s
                  AND edge_response_result_type IN (%s)
                """.formatted(FEDIVERSE_LABEL, FEDIVERSE_PING_PATHS, SEARCH_BOTS_GROUP, FEED_URI_LIST, COUNTRY_FILTER, HIT_OR_MISS_TYPE_LIST);
        return jdbc.queryForObject(sql, (rs, _) -> new CountryClientCounts(
                rs.getLong("fediverse"), rs.getLong("search_bots"), rs.getLong(FIELD_FEEDS)),
                TimestampFormat.sqlValue(from), TimestampFormat.sqlValue(to), country);
    }

    private static HumanTrafficStats toHumanTrafficStats(List<NameResultTypeCount> categories) {
        long total = categories.stream().mapToLong(DashboardService::servedCount).sum();
        long human = categories.stream()
                .filter(c -> "Probable human".equals(c.name()))
                .mapToLong(DashboardService::servedCount)
                .sum();
        return new HumanTrafficStats(human, total);
    }

    // Hit + Miss only: blocked (function/error) requests say nothing about human vs bot.
    private static long servedCount(NameResultTypeCount c) {
        return c.hit() + c.miss();
    }

    // asn is NULL on rows fetched from logs delivered before the field existed (see 025-add-asn),
    // so the join yields NULL name/category for those.
    public List<BotUaRequest> requestsByUserAgent(String ua, Instant from, Instant to) {
        String sql = SQL_SELECT_ASN +
                "c.timestamp, c.client_ip, c.uri_stem, c.referer, c.country, c.status,\n" +
                RESULT_TYPE_GROUP_EXPR + " as result_type\n" +
                "FROM cloudfront_logs c\n" +
                SQL_JOIN_ASN_INFO +
                "WHERE c.user_agent = ?\n" +
                "  AND c.timestamp >= ? AND c.timestamp < ?\n" +
                "ORDER BY c.timestamp DESC, c.id DESC";
        return jdbc.query(sql, BOT_UA_REQUEST_MAPPER, ua, TimestampFormat.sqlValue(from), TimestampFormat.sqlValue(to));
    }

    private static String countryOrDash(String iso) {
        String name = resolveCountryDisplayOrNull(iso);
        return name != null ? name : "-";
    }

    public List<DailyResultTypeCount> requestsPerDayByUserAgent(String ua, Instant from, Instant to) {
        return queryDailyByResultType(SQL_DAILY_SELECT + "  AND user_agent = ?\n" + SQL_DAILY_GROUP_ORDER,
                TimestampFormat.sqlValue(from), TimestampFormat.sqlValue(to), ua);
    }

    // Browser-classified UAs requesting site config files — robots.txt, ads.txt, sitemap.xml,
    // llms.txt, ai.txt and other files real browsers never fetch on their own. Also reports how many other
    // (non-config) requests the same UA made, since a real browser that stumbles into one of
    // these paths still browses the rest of the site, while a bot mostly won't.
    public List<SiteConfigFetcher> browserConfigFetches(Instant from, Instant to, int limit) {
        return jdbc.query("""
                SELECT c.user_agent AS name,
                       SUM(CASE WHEN c.uri_stem IN (%1$s) AND c.edge_response_result_type IN (%3$s) THEN 1 ELSE 0 END) AS hit,
                       SUM(CASE WHEN c.uri_stem IN (%1$s) AND c.edge_response_result_type = 'Miss' THEN 1 ELSE 0 END) AS miss,
                       SUM(CASE WHEN c.uri_stem IN (%1$s) AND c.edge_response_result_type IN (%2$s) THEN 1 ELSE 0 END) AS function,
                       SUM(CASE WHEN c.uri_stem IN (%1$s) AND c.edge_response_result_type = 'Error' THEN 1 ELSE 0 END) AS error,
                       SUM(CASE WHEN c.uri_stem NOT IN (%1$s) THEN 1 ELSE 0 END) AS other_requests
                FROM cloudfront_logs c
                %4$s
                WHERE s.ua_group = 'Browsers'
                  AND c.timestamp BETWEEN ? AND ?
                GROUP BY c.user_agent
                HAVING (hit + miss + function + error) > 0
                ORDER BY other_requests DESC
                """.formatted(SITE_CONFIG_PATHS_SQL_LIST, ResultTypeSql.FUNCTION_TYPE_LIST, ResultTypeSql.HIT_TYPE_LIST, UA_GROUP_JOIN)
                + LIMIT_PARAM,
                SITE_CONFIG_FETCHER_MAPPER,
                TimestampFormat.sqlValue(from), TimestampFormat.sqlValue(to), limit);
    }

    private record IpSeen(String ip, Instant firstSeen, Instant lastSeen) {}

    private static String placeholders(int n) {
        return String.join(",", Collections.nCopies(n, "?"));
    }

    // IPs that presented more than one distinct known-bot identity (ua_name in a bot ua_group)
    // within the range — real crawlers each operate from their own infrastructure and never
    // share an IP, so one IP claiming several of them is UA-spoofed scraping ("face dancing").
    public List<IdentityShift> identityShiftingIps(Instant from, Instant to, int ipLimit, int uaLimit, int urlLimit) {
        List<IpSeen> ips = jdbc.query("""
                SELECT c.client_ip AS ip, MIN(c.timestamp) AS first_seen, MAX(c.timestamp) AS last_seen
                FROM cloudfront_logs c
                %1$s
                WHERE c.timestamp BETWEEN ? AND ?
                  AND s.ua_group IN (%2$s)
                GROUP BY c.client_ip
                HAVING COUNT(DISTINCT c.ua_name) > 1
                ORDER BY last_seen DESC
                LIMIT ?
                """.formatted(UA_GROUP_JOIN, BOT_UA_GROUPS_SQL_LIST),
                (rs, _) -> new IpSeen(rs.getString("ip"),
                        Instant.parse(rs.getString("first_seen")), Instant.parse(rs.getString("last_seen"))),
                TimestampFormat.sqlValue(from), TimestampFormat.sqlValue(to), ipLimit);
        if (ips.isEmpty()) return List.of();

        List<String> ipValues = ips.stream().map(IpSeen::ip).toList();
        String inClause = placeholders(ipValues.size());

        Map<String, List<NameCount>> userAgentsByIp = new LinkedHashMap<>();
        var uaArgs = new ArrayList<>();
        uaArgs.add(TimestampFormat.sqlValue(from));
        uaArgs.add(TimestampFormat.sqlValue(to));
        uaArgs.addAll(ipValues);
        uaArgs.add(uaLimit);
        jdbc.query("""
                SELECT client_ip, name, count FROM (
                    SELECT client_ip, user_agent AS name, COUNT(*) AS count,
                           ROW_NUMBER() OVER (PARTITION BY client_ip ORDER BY COUNT(*) DESC) AS rn
                    FROM cloudfront_logs
                    WHERE timestamp BETWEEN ? AND ? AND client_ip IN (%s)
                    GROUP BY client_ip, user_agent
                )
                WHERE rn <= ?
                ORDER BY client_ip, count DESC
                """.formatted(inClause),
                (RowCallbackHandler) (rs ->
                        userAgentsByIp.computeIfAbsent(rs.getString(COL_CLIENT_IP), _ -> new ArrayList<>())
                                .add(new NameCount(rs.getString("name"), rs.getLong(COUNT_FIELD)))),
                uaArgs.toArray());

        record UrlAgg(String ip, String name, long hit, long miss, long function, long error) {}
        List<UrlAgg> urlAggs = new ArrayList<>();
        var urlArgs = new ArrayList<>();
        urlArgs.add(TimestampFormat.sqlValue(from));
        urlArgs.add(TimestampFormat.sqlValue(to));
        urlArgs.addAll(ipValues);
        urlArgs.add(urlLimit);
        jdbc.query("""
                SELECT client_ip, name, hit, miss, function, error FROM (
                    SELECT *,
                        ROW_NUMBER() OVER (PARTITION BY client_ip ORDER BY (hit + miss + function + error) DESC) AS rn
                    FROM (
                        SELECT client_ip, uri_stem AS name,
                            %s
                        FROM cloudfront_logs
                        WHERE timestamp BETWEEN ? AND ? AND client_ip IN (%s)
                        GROUP BY client_ip, uri_stem
                    )
                )
                WHERE rn <= ?
                ORDER BY client_ip, (hit + miss + function + error) DESC
                """.formatted(RESULT_TYPE_SUMS, inClause),
                (RowCallbackHandler) (rs ->
                        urlAggs.add(new UrlAgg(rs.getString(COL_CLIENT_IP), rs.getString("name"),
                                rs.getLong("hit"), rs.getLong("miss"), rs.getLong(FIELD_FUNCTION), rs.getLong(FIELD_ERROR)))),
                urlArgs.toArray());
        if (urlAggs.isEmpty()) {
            return ips.stream()
                    .map(ip -> new IdentityShift(ip.ip(), ip.firstSeen(), ip.lastSeen(),
                            userAgentsByIp.getOrDefault(ip.ip(), List.of()), List.of()))
                    .toList();
        }

        // Which of the IP's user agents fetched each of the (ip, url) pairs just selected above —
        // scoped to that exact pair list so a prolific IP's thousands of other URLs aren't scanned.
        Map<String, Map<String, List<String>>> userAgentsByIpUrl = new LinkedHashMap<>();
        var pairArgs = new ArrayList<>();
        pairArgs.add(TimestampFormat.sqlValue(from));
        pairArgs.add(TimestampFormat.sqlValue(to));
        for (UrlAgg u : urlAggs) {
            pairArgs.add(u.ip());
            pairArgs.add(u.name());
        }
        String pairPlaceholders = urlAggs.stream().map(_ -> "(?,?)").collect(Collectors.joining(","));
        jdbc.query("""
                SELECT DISTINCT client_ip, uri_stem, user_agent
                FROM cloudfront_logs
                WHERE timestamp BETWEEN ? AND ?
                  AND (client_ip, uri_stem) IN (VALUES %s)
                """.formatted(pairPlaceholders),
                (RowCallbackHandler) (rs ->
                        userAgentsByIpUrl.computeIfAbsent(rs.getString(COL_CLIENT_IP), _ -> new LinkedHashMap<>())
                                .computeIfAbsent(rs.getString(COL_URI_STEM), _ -> new ArrayList<>())
                                .add(rs.getString(COL_USER_AGENT))),
                pairArgs.toArray());

        Map<String, List<IdentityShift.IdentityShiftUrl>> urlsByIp = new LinkedHashMap<>();
        for (UrlAgg u : urlAggs) {
            List<String> uas = userAgentsByIpUrl.getOrDefault(u.ip(), Map.of()).getOrDefault(u.name(), List.of());
            urlsByIp.computeIfAbsent(u.ip(), _ -> new ArrayList<>())
                    .add(new IdentityShift.IdentityShiftUrl(u.name(), u.hit(), u.miss(), u.function(), u.error(), uas));
        }

        return ips.stream()
                .map(ip -> new IdentityShift(ip.ip(), ip.firstSeen(), ip.lastSeen(),
                        userAgentsByIp.getOrDefault(ip.ip(), List.of()),
                        urlsByIp.getOrDefault(ip.ip(), List.of())))
                .toList();
    }

    // Link-preview crawler UA substrings, classifier ua_names and click-through referer domains for each
    // known social/messaging network. Order matters: first match wins for requests that could match more
    // than one. excludeRootUri drops hits on "/" for networks whose crawlers poll the home page so often
    // that the genuine article previews would be buried.
    private record SocialNetworkRule(String label, List<String> userAgentPatterns, List<String> refererDomains,
                                     List<String> uaNames, boolean excludeRootUri) {
        SocialNetworkRule(String label, List<String> userAgentPatterns, List<String> refererDomains) {
            this(label, userAgentPatterns, refererDomains, List.of(), false);
        }
    }

    private static final List<SocialNetworkRule> SOCIAL_NETWORK_RULES = List.of(
            // Fediverse instances fan out a preview fetch per server, with UA strings too varied to match
            // by substring — rely on the classified UA name instead. (excludeRootUri's '/' overlaps
            // FEDIVERSE_PING_PATHS; the query's '%/' scope already excludes the other two paths.)
            new SocialNetworkRule("Fediverse", List.of(), List.of(), List.of(FEDIVERSE_LABEL), true),
            // WhatsApp's in-app link preview fetcher never sends a Referer header — UA only.
            new SocialNetworkRule("WhatsApp", List.of("%WhatsApp%"), List.of()),
            new SocialNetworkRule("Facebook", List.of("%facebookexternalhit%", "%FacebookBot%"), List.of("facebook.com")));

    // Builds "CASE WHEN ... THEN 'label' ... END", appending a '?' placeholder (and its value, in the
    // same order) to params for every user-agent/referer pattern — referer domains are anchored to the
    // whole host (scheme + optional "www." + domain, followed by "/", ":" or end-of-string) so e.g.
    // "facebook.com" never matches "...notfacebook.com/..." (substring) nor
    // "https://facebook.com.evil.example/..." (prefix only).
    private static String socialNetworkCaseSql(List<Object> params) {
        StringBuilder sql = new StringBuilder("CASE\n");
        for (SocialNetworkRule rule : SOCIAL_NETWORK_RULES) {
            List<String> conditions = new ArrayList<>();
            for (String uaPattern : rule.userAgentPatterns()) {
                conditions.add("user_agent LIKE ?");
                params.add(uaPattern);
            }
            for (String uaName : rule.uaNames()) {
                conditions.add(UA_NAME_FILTER);
                params.add(uaName);
            }
            for (String domain : rule.refererDomains()) {
                addRefererConditions(domain, conditions, params);
            }
            String match = String.join(" OR ", conditions);
            if (rule.excludeRootUri()) match = "(" + match + ") AND uri_stem <> '/'";
            sql.append("  WHEN ").append(match).append(" THEN '").append(rule.label()).append("'\n");
        }
        return sql.append("END").toString();
    }

    private static void addRefererConditions(String domain, List<String> conditions, List<Object> params) {
        for (String scheme : List.of("http://", "https://")) {
            for (String prefix : List.of("", "www.")) {
                String host = scheme + prefix + domain;
                conditions.add("(referer = ? OR referer LIKE ? OR referer LIKE ?)");
                params.add(host);
                params.add(host + "/%");
                params.add(host + ":%");
            }
        }
    }

    private static final RowMapper<UnknownUaRequest> UNKNOWN_UA_REQUEST_MAPPER = (rs, _) ->
            new UnknownUaRequest(Instant.parse(rs.getString(COL_TIMESTAMP)), rs.getString(COL_USER_AGENT), rs.getString(COL_URI_STEM),
                    rs.getLong("hit"), rs.getLong("miss"), rs.getLong(FIELD_FUNCTION), rs.getLong(FIELD_ERROR));

    private static SocialNetworkRequest socialNetworkRequest(ResultSet rs) throws SQLException {
        String countryName = resolveCountryDisplayOrNull(rs.getString(COL_COUNTRY));
        return new SocialNetworkRequest(Instant.parse(rs.getString(COL_TIMESTAMP)), rs.getString(COL_USER_AGENT),
                rs.getString("ua_name"), rs.getString(COL_URI_STEM), countryName == null ? "-" : countryName);
    }

    // Most recent requests attributed to each known social/messaging network within the range,
    // capped per network so one dominant network can't crowd the others out. Restricted to URIs
    // ending in "/" (webpages) — static assets a preview crawler also fetches are noise here — and to
    // real traffic: a Filtered or Error response says nothing about a shared link.
    public Map<String, List<SocialNetworkRequest>> socialNetworkRequests(Instant from, Instant to, int limitPerNetwork) {
        List<Object> params = new ArrayList<>();
        String caseSql = socialNetworkCaseSql(params);
        params.add(TimestampFormat.sqlValue(from));
        params.add(TimestampFormat.sqlValue(to));
        params.add(limitPerNetwork);

        Map<String, List<SocialNetworkRequest>> byNetwork = new LinkedHashMap<>();
        for (SocialNetworkRule rule : SOCIAL_NETWORK_RULES) byNetwork.put(rule.label(), new ArrayList<>());

        jdbc.query("""
                SELECT network, timestamp, user_agent, ua_name, uri_stem, country
                FROM (
                    SELECT *, ROW_NUMBER() OVER (PARTITION BY network ORDER BY timestamp DESC) AS rn
                    FROM (
                        SELECT timestamp, user_agent, ua_name, uri_stem, country,
                               %s AS network
                        FROM cloudfront_logs
                        WHERE timestamp BETWEEN ? AND ?
                          AND uri_stem LIKE '%%/'
                          AND %s
                    )
                    WHERE network IS NOT NULL
                )
                WHERE rn <= ?
                ORDER BY network, timestamp DESC
                """.formatted(caseSql, RESULT_TYPE_HIT_OR_MISS),
                (RowCallbackHandler) (rs ->
                        byNetwork.get(rs.getString("network")).add(socialNetworkRequest(rs))),
                params.toArray());
        return byNetwork;
    }

    // Hit/Miss/Filtered/Error split per network over the same requests as socialNetworkRequests, but
    // keeping every result type so the Filtered and Error share is visible.
    public Map<String, NameResultTypeCount> socialNetworkResultTypes(Instant from, Instant to) {
        List<Object> params = new ArrayList<>();
        String caseSql = socialNetworkCaseSql(params);
        params.add(TimestampFormat.sqlValue(from));
        params.add(TimestampFormat.sqlValue(to));

        Map<String, NameResultTypeCount> byNetwork = new LinkedHashMap<>();
        for (SocialNetworkRule rule : SOCIAL_NETWORK_RULES) {
            byNetwork.put(rule.label(), new NameResultTypeCount(rule.label(), 0, 0, 0, 0));
        }
        jdbc.query("SELECT network AS name, " + RESULT_TYPE_SUMS + "\n" + """
                FROM (
                    SELECT edge_response_result_type, %s AS network
                    FROM cloudfront_logs
                    WHERE timestamp BETWEEN ? AND ?
                      AND uri_stem LIKE '%%/'
                )
                WHERE network IS NOT NULL
                GROUP BY network
                """.formatted(caseSql),
                NAME_RESULT_TYPE_COUNT_MAPPER,
                params.toArray()).forEach(row -> byNetwork.put(row.name(), row));
        return byNetwork;
    }

    // Feed Readers page: requests on a feed URI from the classified user agents (ua_name) of the 'Feed Readers' group.
    // Off-feed requests (home page, favicon, articles) are ignored, so readers that also fetch those still count.
    private static final String FEED_READER_FILTER = """
            uri_stem IN (%s)
              AND ua_name IN (SELECT ua_label FROM static_ua WHERE ua_group = 'Feed Readers')""".formatted(FEED_URI_LIST);

    public List<NameResultTypeCount> feedReaderUserAgents(Instant from, Instant to, int limit) {
        return uaResultTypesByFilter(FEED_READER_FILTER, List.of(), from, to, limit);
    }

    // Subscribers per day, for each feed reader (ua_name of the 'Feed Readers' group) seen on a feed URI that day:
    // - it announces a count in its user agent ("7 subscribers", "1 subscriber"): the highest announced that day
    //   (a count can change mid-day), whatever the number of requests or IPs;
    // - otherwise: 1 per distinct (user agent, source) pair that day, where the source is the whole ASN when it is a
    //   hosting one (a hosted reader polls from many IPs) and the client IP otherwise (one IP, one user on an ISP).
    //   Rows ingested before the asn field existed have no ASN and fall back to the IP.
    //   Repeated requests never accumulate.
    private static final Pattern SUBSCRIBERS_PATTERN = Pattern.compile("(\\d+) subscribers?\\b", Pattern.CASE_INSENSITIVE);

    public List<DailyNameCount> feedSubscribersPerDay(Instant from, Instant to) {
        String sql = """
                SELECT date(timestamp) AS day, ua_name, user_agent,
                       CASE WHEN a.category = 'hosting' THEN 'AS' || cloudfront_logs.asn ELSE client_ip END AS source
                FROM cloudfront_logs
                LEFT JOIN asn_info a ON a.asn = cloudfront_logs.asn
                WHERE timestamp BETWEEN ? AND ?
                  AND %s
                GROUP BY day, ua_name, user_agent, source
                ORDER BY day, ua_name
                """.formatted(FEED_READER_FILTER);
        Map<String, long[]> byDayAndReader = new LinkedHashMap<>(); // {max announced, anonymous pairs}
        jdbc.query(sql, rs -> {
            long announced = announcedSubscribers(rs.getString("user_agent"));
            long[] counts = byDayAndReader.computeIfAbsent(rs.getString("day") + "|" + rs.getString("ua_name"), _ -> new long[2]);
            if (announced > 0) {
                counts[0] = Math.max(counts[0], announced);
            } else {
                counts[1]++;
            }
        }, TimestampFormat.sqlValue(from), TimestampFormat.sqlValue(to));
        return byDayAndReader.entrySet().stream()
                .map(e -> {
                    String[] key = e.getKey().split("\\|", 2);
                    long[] counts = e.getValue();
                    return new DailyNameCount(LocalDate.parse(key[0]), key[1], counts[0] > 0 ? counts[0] : counts[1]);
                })
                .toList();
    }

    // 0 when the user agent announces no count.
        static long announcedSubscribers(String userAgent) {
        Matcher m = SUBSCRIBERS_PATTERN.matcher(userAgent == null ? "" : userAgent);
        return m.find() ? Math.max(1, Long.parseLong(m.group(1))) : 0;
    }

    // Blog book covers: webp or jpg files under /assets/posts*.
    private static final String COVER_FILTER = "uri_stem LIKE '/assets/posts%' AND (uri_stem LIKE '%.webp' OR uri_stem LIKE '%.jpg')";
    private static final String COVER_BLOG_REFERER_PREFIX = "https://post-tenebras-lire.net";

    public List<NameResultTypeCount> coverUserAgents(Instant from, Instant to, int limit) {
        return uaResultTypesByFilter(COVER_FILTER, List.of(), from, to, limit);
    }

    // Per raw user agent string: requests, plus how many come from "Probable human" (ip, ua) pairs.
    public List<CoverUserAgent> coverUserAgentTable(Instant from, Instant to, int limit) {
        String sql = pairClassCte("") + """
                SELECT c.user_agent AS name,
                       SUM(CASE WHEN pc.category = 'Probable human' THEN 1 ELSE 0 END) AS human,
                       SUM(CASE WHEN c.referer LIKE ? THEN 1 ELSE 0 END) AS blog,
                       SUM(CASE WHEN c.referer LIKE ? THEN 0 ELSE 1 END) AS other,
                       %s
                FROM cloudfront_logs c
                JOIN pair_class pc ON c.client_ip = pc.client_ip AND c.user_agent = pc.user_agent
                WHERE c.timestamp BETWEEN ? AND ?
                  AND %s
                GROUP BY c.user_agent
                ORDER BY (hit + miss + function + error) DESC
                LIMIT ?
                """.formatted(ResultTypeSql.resultTypeSums("c"), COVER_FILTER);
        String fromSql = TimestampFormat.sqlValue(from);
        String toSql = TimestampFormat.sqlValue(to);
        String blogLike = COVER_BLOG_REFERER_PREFIX + "%";
        return jdbc.query(sql, (rs, _) -> new CoverUserAgent(rs.getString("name"), rs.getLong(FIELD_HUMAN),
                rs.getLong("blog"), rs.getLong("other"),
                rs.getLong("hit"), rs.getLong("miss"), rs.getLong(FIELD_FUNCTION), rs.getLong(FIELD_ERROR)),
                fromSql, toSql, blogLike, blogLike, fromSql, toSql, limit);
    }

    public List<DailyResultTypeCount> coverRequestsPerDay(Instant from, Instant to) {
        String sql = SQL_DAILY_SELECT + andClause(COVER_FILTER) + SQL_DAILY_GROUP_ORDER;
        return queryDailyByResultType(sql, TimestampFormat.sqlValue(from), TimestampFormat.sqlValue(to));
    }

    // Cover hits split by whether the referer starts with the blog URL ("From the blog") or not ("Other").
    public List<NameCount> coverRefererSplit(Instant from, Instant to) {
        String sql = """
                SELECT CASE WHEN referer LIKE ? THEN 'From the blog' ELSE 'Other' END as name, COUNT(*) as count
                FROM cloudfront_logs
                WHERE timestamp BETWEEN ? AND ?
                  AND %s
                GROUP BY name
                ORDER BY count DESC
                """.formatted(COVER_FILTER);
        return jdbc.query(sql, NAME_COUNT_MAPPER, COVER_BLOG_REFERER_PREFIX + "%",
                TimestampFormat.sqlValue(from), TimestampFormat.sqlValue(to));
    }

}
