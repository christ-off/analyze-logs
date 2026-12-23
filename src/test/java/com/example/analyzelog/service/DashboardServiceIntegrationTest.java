package com.example.analyzelog.service;

import com.example.analyzelog.model.AsnInfo;
import com.example.analyzelog.model.BotUaRequest;
import com.example.analyzelog.model.CloudFrontLogEntry;
import com.example.analyzelog.model.CountryResultTypeCount;
import com.example.analyzelog.model.DailyNameCount;
import com.example.analyzelog.model.DailyResultTypeCount;
import com.example.analyzelog.model.HumanTrafficStats;
import com.example.analyzelog.model.CoverUserAgent;
import com.example.analyzelog.model.NameCount;
import com.example.analyzelog.model.NameHumanTrafficStats;
import com.example.analyzelog.model.NameResultTypeCount;
import com.example.analyzelog.model.SocialNetworkRequest;
import com.example.analyzelog.repository.AsnInfoRepository;
import com.example.analyzelog.repository.LogRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import org.springframework.jdbc.core.JdbcTemplate;

import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class DashboardServiceIntegrationTest {

    @TempDir
    static Path tempDir;

    @DynamicPropertySource
    static void overrideDataSource(DynamicPropertyRegistry registry) {
        String dbUrl = "jdbc:sqlite:" + tempDir.resolve("dashboard-test.db");
        registry.add("spring.datasource.url", () -> dbUrl);
        registry.add("app.db-path", () -> tempDir.resolve("dashboard-test.db").toString());
        registry.add("referer-filter.self-referers[0]", () -> "https://post-tenebras-lire.net/");
        registry.add("referer-filter.self-referers[1]", () -> "http://post-tenebras-lire.net/");
    }

    @Autowired
    LogRepository repository;

    @Autowired
    AsnInfoRepository asnInfoRepository;

    @Autowired
    DashboardService dashboardService;

    @Autowired
    SecurityScanReportService reportService;

    @Autowired
    JdbcTemplate testJdbc;

    @BeforeEach
    void clearLogs() {
        testJdbc.update("DELETE FROM cloudfront_logs");
    }

    @Test
    void countryTopUserAgentsByResultType_filtersToCountryAndCountsPerResultType() {
        Instant from = Instant.now();
        repository.saveEntries("logs/country-ua-split-test.gz", List.of(
                entryWithUaAndCountryAndResultType(UA_CHROME_WINDOWS, "FR", "Hit"),
                entryWithUaAndCountryAndResultType(UA_CHROME_WINDOWS, "FR", "Hit"),
                entryWithUaAndCountryAndResultType(UA_CHROME_WINDOWS, "FR", "Miss"),
                entryWithUaAndCountryAndResultType(UA_FIREFOX_LINUX,  "FR", "Error"),
                entryWithUaAndCountryAndResultType(UA_CHROME_WINDOWS, "US", "Hit")  // different country — must not appear
        ));

        var result = dashboardService.countryTopUserAgentsByResultType("FR", from, Instant.now().plusSeconds(5), 10);

        assertFalse(result.isEmpty());
        var chrome = result.stream().filter(r -> "Chrome / Windows".equals(r.name())).findFirst().orElseThrow();
        assertEquals(2, chrome.hit());
        assertEquals(1, chrome.miss());
        assertEquals(0, chrome.error());

        var firefox = result.stream().filter(r -> "Firefox / Linux".equals(r.name())).findFirst().orElseThrow();
        assertEquals(1, firefox.error());

        // US entry must not inflate FR counts
        long totalHits = result.stream().mapToLong(NameResultTypeCount::hit).sum();
        assertEquals(2, totalHits);
    }

    @Test
    void countryTopUserAgentsByResultType_countsRefreshHitAsHit() {
        Instant from = Instant.now();
        repository.saveEntries("logs/country-ua-refreshhit-test.gz", List.of(
                entryWithUaAndCountryAndResultType(UA_CHROME_WINDOWS, "FR", "Hit"),
                entryWithUaAndCountryAndResultType(UA_CHROME_WINDOWS, "FR", "RefreshHit"),
                entryWithUaAndCountryAndResultType(UA_CHROME_WINDOWS, "FR", "Miss")
        ));

        var result = dashboardService.countryTopUserAgentsByResultType("FR", from, Instant.now().plusSeconds(5), 10);

        var chrome = result.stream().filter(r -> "Chrome / Windows".equals(r.name())).findFirst().orElseThrow();
        assertEquals(2, chrome.hit());
        assertEquals(1, chrome.miss());
    }

    @Test
    void topUrlsByResultType_excludesStaticExtensions() {
        Instant from = Instant.now();
        repository.saveEntries("logs/urls-split-filter-test.gz", List.of(
                entryWithUri("/index.html"),
                entryWithUri("/about.html"),
                entryWithUri("/about.html"),
                entryWithUri("/style.css"),
                entryWithUri("/app.js"),
                entryWithUri("/logo.png"),
                entryWithUri("/icon.svg")
        ));

        var result = dashboardService.topUrlsByResultType(from, Instant.now().plusSeconds(5), 10);

        var names = result.stream().map(r -> r.name()).toList();
        assertTrue(names.contains("/about.html"));
        assertTrue(names.contains("/index.html"));
        assertFalse(names.contains("/style.css"));
        assertFalse(names.contains("/app.js"));
        assertFalse(names.contains("/logo.png"));
        assertFalse(names.contains("/icon.svg"));
    }

    @Test
    void topUrlsByResultType_countsResultTypesAndAggregatesPhpWordPress() {
        Instant from = Instant.now();
        repository.saveEntries("logs/urls-split-rt-test.gz", List.of(
                entryWithUriAndResultType("/index.html", "Hit"),
                entryWithUriAndResultType("/index.html", "Miss"),
                entryWithUriAndResultType("/page.php",   "Hit"),
                entryWithUriAndResultType("/other.php",  "Error"),
                entryWithUriAndResultType("/wp-login.php", "Miss"),
                entryWithUriAndResultType("/wp-content/themes/style", "Hit")
        ));

        var result = dashboardService.topUrlsByResultType(from, Instant.now().plusSeconds(5), 10);

        var names = result.stream().map(r -> r.name()).toList();
        assertTrue(names.contains("/index.html"));
        assertTrue(names.contains("Security scans"));
        assertFalse(names.contains("/page.php"));
        assertFalse(names.contains("/wp-login.php"));

        var index = result.stream().filter(r -> "/index.html".equals(r.name())).findFirst().orElseThrow();
        assertEquals(1, index.hit());
        assertEquals(1, index.miss());

        var phpWp = result.stream().filter(r -> "Security scans".equals(r.name())).findFirst().orElseThrow();
        assertEquals(2, phpWp.hit());
        assertEquals(1, phpWp.error());
        assertEquals(1, phpWp.miss());
    }

    @Test
    void topUrlsByResultType_excludesFediversePingPaths() {
        Instant from = Instant.now();
        // The '/' row keeps only the human hit; /index.html disappears with its only (ping) hit.
        var entries = new ArrayList<>(fediPingEntries("US"));
        entries.add(entryWithUaAndUri(UA_CHROME_WINDOWS, "/"));
        repository.saveEntries("logs/urls-split-fedi-pings-test.gz", entries);

        var result = dashboardService.topUrlsByResultType(from, Instant.now().plusSeconds(5), 10);

        var slash = result.stream().filter(r -> "/".equals(r.name())).findFirst().orElseThrow();
        assertEquals(1, slash.hit(), "the Fediverse '/' ping is excluded, the human hit remains");

        var names = result.stream().map(r -> r.name()).toList();
        assertFalse(names.contains("/index.html"), "its only hit was a Fediverse ping");
        assertTrue(names.contains("/@user/101/"), "a real Fediverse fetch still shows up");
    }

    @Test
    void countryUrlsByResultType_countsPerResultTypeAndExcludesStaticExtensions() {
        Instant from = Instant.now();
        repository.saveEntries("logs/country-urls-split-test.gz", List.of(
                entryWithCountryAndUriAndResultType("FR", "/index.html", "Hit"),
                entryWithCountryAndUriAndResultType("FR", "/index.html", "Hit"),
                entryWithCountryAndUriAndResultType("FR", "/index.html", "Miss"),
                entryWithCountryAndUriAndResultType("FR", "/page.php",   "Error"),
                entryWithCountryAndUriAndResultType("FR", "/style.css",  "Hit"),  // excluded
                entryWithCountryAndUriAndResultType("US", "/index.html", "Hit")   // different country
        ));

        var result = dashboardService.countryUrlsByResultType("FR", from, Instant.now().plusSeconds(5), 10);

        var names = result.stream().map(r -> r.name()).toList();
        assertTrue(names.contains("/index.html"));
        assertTrue(names.contains("Security scans"));
        assertFalse(names.contains("/style.css"), "static extensions must be excluded");

        var index = result.stream().filter(r -> "/index.html".equals(r.name())).findFirst().orElseThrow();
        assertEquals(2, index.hit());
        assertEquals(1, index.miss());

        // US entries must not appear
        long total = result.stream().mapToLong(r -> r.hit() + r.miss() + r.function() + r.error()).sum();
        assertEquals(4, total);
    }

    @Test
    void countryStats_countsResultTypesAndHumanShare() {
        Instant from = Instant.now();
        repository.saveEntries("logs/country-stats-test.gz", List.of(
                entryWithCountryAndResultType("IE", "Hit"),
                entryWithCountryAndResultType("IE", "Error"),
                entryWithCountryAndResultType("NZ", "Miss"),
                makeEntry(Instant.now(), "SFO53-P7", "1.2.3.4", "/feed.xml", null,
                        UA_FEDI_MASTODON, "IE", "Hit"),
                makeEntry(Instant.now(), "SFO53-P7", "1.2.3.4", "/", null,
                        UA_GOOGLEBOT, "IE", "Hit"),
                // Search bot hitting an error must not count towards searchBots (Hit/Miss only, like feeds).
                makeEntry(Instant.now(), "SFO53-P7", "1.2.3.4", "/", null,
                        UA_GOOGLEBOT, "IE", "Error"),
                // Fediverse hitting an error must not count towards fediverse either (Hit/Miss only).
                makeEntry(Instant.now(), "SFO53-P7", "1.2.3.4", "/feed.xml", null,
                        UA_FEDI_MASTODON, "IE", "Error")
        ));

        var result = dashboardService.countryStats(from, Instant.now().plusSeconds(5));

        var ie = result.stream().filter(r -> "IE".equals(r.code())).findFirst().orElseThrow();
        assertEquals("Ireland", ie.name());
        assertEquals(6, ie.total());
        assertEquals(1, ie.fediverse());
        assertEquals(3, ie.hit());
        assertEquals(3, ie.error());
        assertEquals(3, ie.nonWebpRequests()); // served (Hit/Miss) only
        assertEquals(1, ie.searchBots());
        assertEquals(1, ie.feeds());
        assertTrue(ie.humanPercentage() >= 0 && ie.humanPercentage() <= 100);
    }

    @Test
    void countryStats_fediverseColumnExcludesPingPaths() {
        Instant from = Instant.now();
        var entries = new ArrayList<>(fediPingEntries("IE"));
        // the exclusion is Fediverse-scoped: a human home-page view still counts
        entries.add(makeEntry(Instant.now(), "SFO53-P7", "1.2.3.4", "/", null, UA_CHROME_WINDOWS, "IE", "Hit"));
        repository.saveEntries("logs/country-stats-fedi-pings-test.gz", entries);

        var result = dashboardService.countryStats(from, Instant.now().plusSeconds(5));

        var ie = result.stream().filter(r -> "IE".equals(r.code())).findFirst().orElseThrow();
        assertEquals(1, ie.fediverse(), "only the post fetch counts — the ping paths are excluded");
        assertEquals(5, ie.total(), "the excluded rows still count in the result-type totals");
    }

    @Test
    void topAsnsByResultType_countsPerResultTypeAndIgnoresRowsWithoutAsn() {
        Instant from = Instant.now();
        repository.saveEntries("logs/asn-split-test.gz", List.of(
                entryWithAsnAndResultType("24940", "Hit"),
                entryWithAsnAndResultType("24940", "Hit"),
                entryWithAsnAndResultType("24940", "Error"),
                entryWithAsnAndResultType("16276", "Miss"),
                entryWithAsnAndResultType(null, "Hit")
        ));

        var result = dashboardService.topAsnsByResultType(from, Instant.now().plusSeconds(5));

        assertEquals(2, result.size());
        assertEquals("24940", result.get(0).asn());
        assertEquals(2, result.get(0).hit());
        assertEquals(1, result.get(0).error());
        assertEquals("16276", result.get(1).asn());
        assertEquals(1, result.get(1).miss());
    }

    @Test
    void topAsnsByResultType_labelsWithDownloadedNamesAndFallsBackToTheNumber() {
        Instant from = Instant.now();
        asnInfoRepository.replaceAll(List.of(new AsnInfo("24940", "HETZNER-AS", "Hetzner Online GmbH", "DE", "hosting")));
        repository.saveEntries("logs/asn-names-test.gz", List.of(
                entryWithAsnAndResultType("24940", "Hit"),
                entryWithAsnAndResultType("24940", "Hit"),
                entryWithAsnAndResultType("16276", "Miss")
        ));

        var result = dashboardService.topAsnsByResultType(from, Instant.now().plusSeconds(5));

        assertEquals(2, result.size());
        assertEquals("Hetzner Online GmbH", result.get(0).name());
        assertEquals("hosting", result.get(0).category());
        assertEquals(2, result.get(0).hit());
        assertEquals("16276", result.get(1).asn());
        assertNull(result.get(1).name());
    }

    @Test
    void asnInfoRepository_replaceAllReplacesPreviousNames() {
        asnInfoRepository.replaceAll(List.of(new AsnInfo("1", "A", "First", "US", null)));
        asnInfoRepository.replaceAll(List.of(new AsnInfo("2", "B", "Second", "FR", "hosting")));

        assertEquals(1, asnInfoRepository.count());
    }

    @Test
    void asnTitle_combinesAsNumberNameAndCategory() {
        asnInfoRepository.replaceAll(List.of(new AsnInfo("24940", "HETZNER-AS", "Hetzner Online GmbH", "DE", "hosting")));

        assertEquals("AS24940 - Hetzner Online GmbH - hosting", dashboardService.asnTitle("24940"));
    }

    @Test
    void asnTitle_omitsPartsWhenTheRowIsMissingOrBlank() {
        asnInfoRepository.replaceAll(List.of());
        assertEquals("AS16276", dashboardService.asnTitle("16276"));

        asnInfoRepository.replaceAll(List.of(new AsnInfo("99999", "X-AS", null, null, null)));
        assertEquals("AS99999", dashboardService.asnTitle("99999"));
    }

    @Test
    void asnTopUserAgentsByResultType_countsPerResultTypeAndFiltersToAsn() {
        Instant from = Instant.now();
        repository.saveEntries("logs/asn-ua-split-test.gz", List.of(
                entryWithAsnUaUriAndResultType("24940", UA_CHROME_WINDOWS, "/index.html", "Hit"),
                entryWithAsnUaUriAndResultType("24940", UA_CHROME_WINDOWS, "/feed.xml",   "Miss"),
                entryWithAsnUaUriAndResultType("24940", UA_FIREFOX_LINUX,  "/index.html", "Hit"),
                entryWithAsnUaUriAndResultType("16276", UA_CHROME_WINDOWS, "/index.html", "Hit")  // different ASN — must not appear
        ));

        var result = dashboardService.asnTopUserAgentsByResultType("24940", from, Instant.now().plusSeconds(5), 10);

        assertEquals(2, result.size());
        NameResultTypeCount chrome = result.stream().filter(r -> "Chrome / Windows".equals(r.name())).findFirst().orElseThrow();
        assertEquals(1, chrome.hit());
        assertEquals(1, chrome.miss());
        NameResultTypeCount firefox = result.stream().filter(r -> "Firefox / Linux".equals(r.name())).findFirst().orElseThrow();
        assertEquals(1, firefox.hit());
    }

    @Test
    void asnUrlsByResultType_countsPerResultTypeAndFiltersToAsn() {
        Instant from = Instant.now();
        repository.saveEntries("logs/asn-url-split-test.gz", List.of(
                entryWithAsnUaUriAndResultType("24940", UA_CHROME_WINDOWS, "/index.html", "Hit"),
                entryWithAsnUaUriAndResultType("24940", UA_CHROME_WINDOWS, "/about.html", "Hit"),
                entryWithAsnUaUriAndResultType("24940", UA_CHROME_WINDOWS, "/about.html", "Miss"),
                entryWithAsnUaUriAndResultType("16276", UA_CHROME_WINDOWS, "/index.html", "Hit")  // different ASN — must not count
        ));

        var result = dashboardService.asnUrlsByResultType("24940", from, Instant.now().plusSeconds(5), 10);

        assertEquals(2, result.size());
        NameResultTypeCount index = result.stream().filter(r -> "/index.html".equals(r.name())).findFirst().orElseThrow();
        assertEquals(1, index.hit());
        NameResultTypeCount about = result.stream().filter(r -> "/about.html".equals(r.name())).findFirst().orElseThrow();
        assertEquals(1, about.hit());
        assertEquals(1, about.miss());
    }

    @Test
    void asnUrlsByResultType_splitsSecurityScansIntoReportSections() {
        Instant from = Instant.now();
        repository.saveEntries("logs/asn-url-sections-test.gz", List.of(
                scanEntry("77001", "9.9.9.9", "/.env", "FunctionGeneratedResponse"),
                scanEntry("77001", "9.9.9.9", "/id_rsa", "FunctionGeneratedResponse"),
                scanEntry("77001", "9.9.9.9", "/wp-login.php", "FunctionGeneratedResponse"),
                scanEntry("77001", "9.9.9.9", "/index.html", "Hit")));

        var names = dashboardService.asnUrlsByResultType("77001", from, Instant.now().plusSeconds(5), 10)
                .stream().map(NameResultTypeCount::name).toList();

        assertTrue(names.containsAll(List.of("Environment files", "SSH and private keys",
                "Framework and debug endpoints", "/index.html")), names.toString());
        assertFalse(names.contains("Security scans"), "ASN page shows sections, not the global label");
    }

    @Test
    void asnSecurityScanReport_groupsFunctionBlockedScansBySection() {
        Instant from = Instant.now();
        repository.saveEntries("logs/asn-scan-report-test.gz", List.of(
                scanEntry("77002", "9.9.9.2", "/id_rsa", "FunctionGeneratedResponse"),
                scanEntry("77002", "9.9.9.1", "/.env", "FunctionGeneratedResponse"),
                scanEntry("77002", "9.9.9.1", "/terraform.tfstate", "FunctionGeneratedResponse"),
                scanEntry("77002", "9.9.9.1", "/.env.local", "Miss"),               // reached origin — not a blocked scan
                scanEntry("77002", "9.9.9.1", "/index.html", "FunctionGeneratedResponse"), // not a scan pattern
                scanEntry("77003", "8.8.8.8", "/.env", "FunctionGeneratedResponse")));     // other ASN

        var report = reportService.asnReport("77002", from, Instant.now().plusSeconds(5));

        assertEquals(List.of("9.9.9.1", "9.9.9.2"), report.ips());
        assertEquals(List.of("Environment files", "Cloud credentials", "SSH and private keys"),
                List.copyOf(report.linesBySection().keySet()));
        assertEquals(1, report.linesBySection().get("Environment files").size());
        assertTrue(report.linesBySection().get("Environment files").getFirst().endsWith("Z  GET /.env"));
        assertTrue(report.toMarkdown().startsWith("# Requests from 9.9.9.1, 9.9.9.2 (AS77002)\n"));
    }

    @Test
    void hasAsnSecurityScans_onlyForFunctionBlockedScans() {
        Instant from = Instant.now();
        repository.saveEntries("logs/asn-has-scans-test.gz", List.of(
                scanEntry("77004", "9.9.9.4", "/.env", "FunctionGeneratedResponse"),
                scanEntry("77005", "9.9.9.5", "/.env", "Miss")));
        Instant to = Instant.now().plusSeconds(5);

        assertTrue(dashboardService.hasAsnSecurityScans("77004", from, to));
        assertFalse(dashboardService.hasAsnSecurityScans("77005", from, to));
        assertTrue(reportService.asnReport("77005", from, to).isEmpty());
    }

    private CloudFrontLogEntry scanEntry(String asn, String clientIp, String uriStem, String responseResultType) {
        return new CloudFrontLogEntry(
                Instant.now(), "SFO53-P7", clientIp, "GET",
                uriStem, 404,
                null, "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36",
                responseResultType, responseResultType, responseResultType,
                null, "US", asn);
    }

    @Test
    void asnRequestsPerDay_countsPerResultType() {
        Instant from = Instant.now();
        repository.saveEntries("logs/asn-requests-per-day-test.gz", List.of(
                entryWithAsnAndResultType("24940", "Hit"),
                entryWithAsnAndResultType("24940", "Hit"),
                entryWithAsnAndResultType("24940", "Miss"),
                entryWithAsnAndResultType("16276", "Hit")  // different ASN — must not count
        ));

        List<DailyResultTypeCount> result = dashboardService.asnRequestsPerDay("24940", from, Instant.now().plusSeconds(5));

        assertFalse(result.isEmpty());
        DailyResultTypeCount today = result.getLast();
        assertEquals(2, today.hit());
        assertEquals(1, today.miss());
        assertEquals(0, today.error());
    }

    @Test
    void blockedFeedReaders_listsPureReadersOnHostingAndBusinessAsns() {
        Instant from = Instant.now();
        asnInfoRepository.replaceAll(List.of(
                new AsnInfo("24940", "HETZNER-AS", "Hetzner Online GmbH", "DE", "hosting"),
                new AsnInfo("16276", "OO-AS188", "Online S.A.S.", "FR", "business"),
                new AsnInfo("9121", "TTNET", "TTNET A.S.", "TR", "isp")));
        repository.saveEntries("logs/blocked-feed-readers-test.gz", List.of(
                // included: pure reader on a hosting ASN, both feed URIs; the served feed request
                // neither counts nor demotes (the UA stays feed-only)
                entryWithAsnUaUriAndResultType("24940", UA_FIREFOX_LINUX, "/feed.xml", "FunctionGeneratedResponse"),
                entryWithAsnUaUriAndResultType("24940", UA_FIREFOX_LINUX, "/rss.xml", "FunctionGeneratedResponse"),
                entryWithAsnUaUriAndResultType("24940", UA_FIREFOX_LINUX, "/feed.xml", "Hit"),
                // included: a business ASN counts like hosting
                entryWithAsnUaUriAndResultType("16276", UA_EDGE_WINDOWS, "/feed.xml", "FunctionGeneratedResponse"),
                // demoted: a single non-feed request drops the whole UA, whatever its result type
                entryWithAsnUaUriAndResultType("24940", UA_CHROME_WINDOWS, "/feed.xml", "FunctionGeneratedResponse"),
                entryWithAsnUaUriAndResultType("24940", UA_CHROME_WINDOWS, "/index.html", "FunctionGeneratedResponse"),
                entryWithAsnUaUriAndResultType("24940", UA_CHROME_MACOS, "/feed.xml", "FunctionGeneratedResponse"),
                entryWithAsnUaUriAndResultType("24940", UA_CHROME_MACOS, "/some-post/", "Hit"),
                // not counted: isp ASN, ASN with no asn_info row (their feed-only UAs stay undemoted)
                entryWithAsnUaUriAndResultType("9121", UA_EDGE_MACOS, "/feed.xml", "FunctionGeneratedResponse"),
                entryWithAsnUaUriAndResultType("99999", UA_EDGE_MACOS, "/feed.xml", "FunctionGeneratedResponse")
        ));

        var result = dashboardService.blockedFeedReaders(from, Instant.now().plusSeconds(5), 10);

        assertEquals(2, result.size());
        assertEquals(UA_FIREFOX_LINUX, result.getFirst().userAgent()); // ordered by blocked count
        assertEquals(2, result.getFirst().count());
        assertEquals(UA_EDGE_WINDOWS, result.get(1).userAgent());
        assertEquals(1, result.get(1).count());
    }

    @Test
    void blockedFediverseApps_countsFilteredHomePageOnlyRequests() {
        Instant from = Instant.now();
        asnInfoRepository.replaceAll(List.of(
                new AsnInfo("24940", "HETZNER-AS", "Hetzner Online GmbH", "DE", "hosting")));
        repository.saveEntries("logs/blocked-fediverse-test.gz", List.of(
                entryWithAsnUaUriAndResultType("24940", UA_FEDI_APP, "/", "FunctionGeneratedResponse"),
                entryWithAsnUaUriAndResultType("24940", UA_FEDI_APP, "/", "FunctionExecutionError"),
                // a served '/' request neither counts nor demotes — it is still the only URI requested
                entryWithAsnUaUriAndResultType("24940", UA_FEDI_APP, "/", "Hit"),
                // a blocked post page counts too (link-preview of an article)
                entryWithAsnUaUriAndResultType("24940", UA_FEDI_APP, "/some-post/", "FunctionGeneratedResponse"),
                // demoted: its '/' was blocked but it also fetched a non-page URI (asset, feed)
                entryWithAsnUaUriAndResultType("24940", UA_FEDI_FOLLOWER, "/", "FunctionGeneratedResponse"),
                entryWithAsnUaUriAndResultType("24940", UA_FEDI_FOLLOWER, "/feed.xml", "Hit"),
                // kept: Mozilla-prefixed UA that declares a URL is not a browser lookalike
                entryWithAsnUaUriAndResultType("24940", "Mozilla/5.0 (compatible; Foo/1.0; +https://foo.example/bot)", "/", "FunctionGeneratedResponse"),
                // excluded: stock desktop-browser UAs (hosted apps pretending to be browsers)
                entryWithAsnUaUriAndResultType("24940", UA_CHROME_WINDOWS, "/", "FunctionGeneratedResponse"),
                entryWithAsnUaUriAndResultType("24940", "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36", "/", "FunctionGeneratedResponse"),
                entryWithAsnUaUriAndResultType("24940", "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:137.0) Gecko/20100101 Firefox/137.0", "/", "FunctionGeneratedResponse"),
                entryWithAsnUaUriAndResultType("24940", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/135.0.0.0 Safari/537.36 Edg/135.0.0.0", "/", "FunctionGeneratedResponse"),
                entryWithAsnUaUriAndResultType("24940", "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.3.1 Safari/605.1.15", "/", "FunctionGeneratedResponse"),
                entryWithAsnUaUriAndResultType("24940", "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.6 Safari/605.1.15", "/", "FunctionGeneratedResponse"),
                entryWithAsnUaUriAndResultType("24940", "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.4 Safari/605.1.15", "/", "FunctionGeneratedResponse"),
                entryWithAsnUaUriAndResultType("24940", "Mozilla/5.0 (iPhone; CPU iPhone OS 15_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/27.2 Mobile/15E148 Safari/604.1", "/", "FunctionGeneratedResponse"),
                entryWithAsnUaUriAndResultType("24940", "Mozilla/5.0 (X11; CrOS x86_64 14541.0.0) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Safari/537.36", "/", "FunctionGeneratedResponse"),
                entryWithAsnUaUriAndResultType("24940", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/132.0.0.0 Safari/537.36 OPR/117.0.0.0 (Edition std-2)", "/", "FunctionGeneratedResponse"),
                entryWithAsnUaUriAndResultType("24940", "Mozilla/5.0 (Macintosh; Intel Mac OS X 12.6; rv:129.0) Gecko/20100101 Firefox/129.0", "/", "FunctionGeneratedResponse"),
                entryWithAsnUaUriAndResultType("24940", "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.4 Safari/605.1.15", "/", "FunctionGeneratedResponse"),
                // excluded: '/' request from an ASN with no asn_info row — nothing counted, UA absent
                entryWithAsnUaUriAndResultType("99999", UA_EDGE_WINDOWS, "/", "FunctionGeneratedResponse")
        ));

        var result = dashboardService.blockedFediverseApps(from, Instant.now().plusSeconds(5), 10);

        assertEquals(2, result.size());
        assertEquals(UA_FEDI_APP, result.getFirst().userAgent());
        assertEquals(3, result.getFirst().count());
        assertEquals("Mozilla/5.0 (compatible; Foo/1.0; +https://foo.example/bot)", result.get(1).userAgent());
    }

    @Test
    void topCountriesByResultType_countsPerResultTypeAndResolvesDisplayName() {
        Instant from = Instant.now();
        repository.saveEntries("logs/countries-split-test.gz", List.of(
                entryWithCountryAndResultType("FR", "Hit"),
                entryWithCountryAndResultType("FR", "Hit"),
                entryWithCountryAndResultType("FR", "Error"),
                entryWithCountryAndResultType("US", "Miss")
        ));

        var result = dashboardService.topCountriesByResultType(from, Instant.now().plusSeconds(5), 10);

        assertFalse(result.isEmpty());
        var fr = result.stream().filter(r -> "FR".equals(r.code())).findFirst().orElseThrow();
        assertEquals("France", fr.name());
        assertEquals(2, fr.hit());
        assertEquals(1, fr.error());
        assertEquals(0, fr.miss());

        var us = result.stream().filter(r -> "US".equals(r.code())).findFirst().orElseThrow();
        assertEquals("United States", us.name());
        assertEquals(1, us.miss());
    }

    @Test
    void topEdgeLocations_resolvesToHumanReadable() {
        Instant from = Instant.now();
        repository.saveEntries("logs/edge-test.gz", List.of(
                entry("SFO53-P7"),
                entry("SFO53-P7"),
                entry("CDG55-P2")
        ));

        var result = dashboardService.topEdgeLocations(from, Instant.now().plusSeconds(5), 10);

        assertFalse(result.isEmpty());
        var top = result.getFirst();
        assertEquals("San Francisco, United States", top.name());
        assertEquals(2, top.count());
    }

    @Test
    void topEdgeLocations_secondEntryIsResolved() {
        Instant from = Instant.now();
        repository.saveEntries("logs/edge-test-2.gz", List.of(
                entry("CDG55-P2"),
                entry("LHR5-P1")
        ));

        var result = dashboardService.topEdgeLocations(from, Instant.now().plusSeconds(5), 10);

        var names = result.stream().map(NameCount::name).toList();
        assertTrue(names.stream().anyMatch(n -> n.contains("Paris")));
        assertTrue(names.stream().anyMatch(n -> n.contains("London")));
    }

    @Test
    void requestsPerDay_countsPerResultType() {
        Instant from = Instant.now();
        repository.saveEntries("logs/result-type-test.gz", List.of(
                entryWithResultType("Hit"),
                entryWithResultType("Hit"),
                entryWithResultType("Miss"),
                entryWithResultType("Error"),
                entryWithResultType("FunctionExecutionError")
        ));

        List<DailyResultTypeCount> result = dashboardService.requestsPerDay(
                from, Instant.now().plusSeconds(5));

        assertFalse(result.isEmpty());
        DailyResultTypeCount today = result.getLast();
        assertEquals(2, today.hit());
        assertEquals(1, today.miss());
        assertEquals(1, today.error());
        assertEquals(1, today.function());
    }

    // Bot UA strings — used by identity-shift and other tests that need bot identifiers
    private static final String UA_CLAUDEBOT = "ClaudeBot/1.0";
    private static final String UA_GOOGLEBOT = "Mozilla/5.0 (compatible; Googlebot/2.1; +http://www.google.com/bot.html)";

    // Real UA strings — ua_name is populated by UserAgentClassifier at insert time
    private static final String UA_FEDI_APP = "Akkoma 3.20.1; https://soc.example.club <a@example.club>";
    private static final String UA_FEDI_FOLLOWER = "Mastodon/4.3 (http.rb/5.2; +https://example.social/)";
    // Mastodon client classified as 'Fediverse' — shared by the countryStats and ping-exclusion tests.
    private static final String UA_FEDI_MASTODON = "http.rb/5.1.1 (Mastodon/4.2.0; +https://example.social/)";
    private static final String UA_CHROME_WINDOWS =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36";
    private static final String UA_CHROME_MACOS =
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 Chrome/139.0.0.0 Safari/537.36";
    private static final String UA_CHROME_ANDROID =
            "Mozilla/5.0 (Linux; Android 10) AppleWebKit/537.36 Chrome/146.0.0.0 Mobile Safari/537.36";
    private static final String UA_FIREFOX_LINUX =
            "Mozilla/5.0 (X11; Linux x86_64; rv:147.0) Gecko/20100101 Firefox/147.0";
    private static final String UA_EDGE_WINDOWS =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/144.0.0.0 Safari/537.36 Edg/144.0.0.0";
    private static final String UA_EDGE_MACOS =
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 Chrome/144.0.0.0 Safari/537.36 Edg/144.0.0.0";
    private static final String UA_SAFARI_IPHONE =
            "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Mobile/15E148 Safari/604.1";
    // One of the /assets/svgs/*.svg files (see DashboardService.HUMAN_EVIDENCE_SVG_PATTERN), any of which
    // counts as human evidence.
    private static final String SVG_HUMAN_BADGE = "/assets/svgs/ecrit-par-un-humain.svg";

    @Test
    void topUserAgentsByResultType_countsPerResultType() {
        Instant from = Instant.now();
        repository.saveEntries("logs/ua-split-test.gz", List.of(
                entryWithUaAndResultType(UA_CHROME_WINDOWS, "Hit"),
                entryWithUaAndResultType(UA_CHROME_WINDOWS, "Hit"),
                entryWithUaAndResultType(UA_CHROME_WINDOWS, "Miss"),
                entryWithUaAndResultType(UA_FIREFOX_LINUX, "Hit"),
                entryWithUaAndResultType(UA_FIREFOX_LINUX, "Error")
        ));

        List<NameResultTypeCount> result = dashboardService.topUserAgentsByResultType(
                from, Instant.now().plusSeconds(5), 10);

        assertFalse(result.isEmpty());
        NameResultTypeCount chrome = result.stream()
                .filter(r -> "Chrome / Windows".equals(r.name()))
                .findFirst().orElseThrow();
        assertEquals(2, chrome.hit());
        assertEquals(1, chrome.miss());
        assertEquals(0, chrome.error());

        NameResultTypeCount firefox = result.stream()
                .filter(r -> "Firefox / Linux".equals(r.name()))
                .findFirst().orElseThrow();
        assertEquals(1, firefox.hit());
        assertEquals(1, firefox.error());
    }

    @Test
    void topUserAgentsByResultType_excludesFediversePingPaths() {
        Instant from = Instant.now();
        var entries = new ArrayList<>(fediPingEntries("US"));
        entries.add(entryWithUaAndUri(UA_CHROME_WINDOWS, "/"));
        repository.saveEntries("logs/ua-split-fedi-pings-test.gz", entries);

        List<NameResultTypeCount> result = dashboardService.topUserAgentsByResultType(
                from, Instant.now().plusSeconds(5), 10);

        NameResultTypeCount fediverse = result.stream()
                .filter(r -> "Fediverse".equals(r.name()))
                .findFirst().orElseThrow();
        assertEquals(1, fediverse.hit(), "only the post fetch counts — the ping paths are excluded");

        NameResultTypeCount chrome = result.stream()
                .filter(r -> "Chrome / Windows".equals(r.name()))
                .findFirst().orElseThrow();
        assertEquals(1, chrome.hit(), "other UAs on a ping path are unaffected");
    }

    @Test
    void uaResultTypes_countsPerType() {
        Instant from = Instant.now();
        repository.saveEntries("logs/ua-rt-test.gz", List.of(
                entryWithUaAndResultType(UA_CHROME_WINDOWS, "Hit"),
                entryWithUaAndResultType(UA_CHROME_WINDOWS, "Hit"),
                entryWithUaAndResultType(UA_CHROME_WINDOWS, "Error"),
                entryWithUaAndResultType(UA_CHROME_WINDOWS, "FunctionGeneratedResponse"),
                entryWithUaAndResultType(UA_CHROME_WINDOWS, "FunctionExecutionError"),
                entryWithUaAndResultType(UA_CHROME_WINDOWS, "FunctionThrottledError"),
                entryWithUaAndResultType(UA_FIREFOX_LINUX,  "Hit")  // different UA — must not appear
        ));

        List<NameCount> result = dashboardService.uaResultTypes(
                "Chrome / Windows", from, Instant.now().plusSeconds(5));

        assertEquals(2, result.stream().filter(n -> "Hit".equals(n.name())).findFirst().orElseThrow().count());
        assertEquals(1, result.stream().filter(n -> "Error".equals(n.name())).findFirst().orElseThrow().count());
        assertEquals(3, result.stream().filter(n -> "Filtered".equals(n.name())).findFirst().orElseThrow().count());
        assertTrue(result.stream().noneMatch(n -> "Miss".equals(n.name())));
        assertTrue(result.stream().noneMatch(n -> n.name().startsWith("Function") && !"Filtered".equals(n.name())));
    }

    @Test
    void uaCountries_resolvesIsoToDisplayName() {
        Instant from = Instant.now();
        repository.saveEntries("logs/ua-countries-test.gz", List.of(
                entryWithUaAndCountry(UA_CHROME_WINDOWS, "FR"),
                entryWithUaAndCountry(UA_CHROME_WINDOWS, "FR"),
                entryWithUaAndCountry(UA_CHROME_WINDOWS, "US"),
                entryWithUaAndCountry(UA_FIREFOX_LINUX,  "DE")  // different UA — must not appear
        ));

        List<NameCount> result = dashboardService.uaCountries(
                "Chrome / Windows", from, Instant.now().plusSeconds(5));

        assertEquals(2, result.stream().filter(n -> "France".equals(n.name())).findFirst().orElseThrow().count());
        assertEquals(1, result.stream().filter(n -> "United States".equals(n.name())).findFirst().orElseThrow().count());
        assertTrue(result.stream().noneMatch(n -> "Germany".equals(n.name())));
    }

    @Test
    void uaUrlsByResultType_excludesStaticAndFiltersToUa() {
        Instant from = Instant.now();
        repository.saveEntries("logs/ua-uri-test.gz", List.of(
                entryWithUaAndUri(UA_CHROME_WINDOWS, "/index.html"),
                entryWithUaAndUri(UA_CHROME_WINDOWS, "/index.html"),
                entryWithUaAndUri(UA_CHROME_WINDOWS, "/style.css"),  // excluded extension
                entryWithUaAndUri(UA_FIREFOX_LINUX,  "/about.html")  // different UA — must not appear
        ));

        List<NameResultTypeCount> result = dashboardService.uaUrlsByResultType(
                "Chrome / Windows", from, Instant.now().plusSeconds(5), 10);

        var names = result.stream().map(NameResultTypeCount::name).toList();
        assertTrue(names.contains("/index.html"));
        assertFalse(names.contains("/style.css"));
        assertFalse(names.contains("/about.html"));
    }

    @Test
    void uaUrlsByResultType_aggregatesPhpUrlsUnderPhpWordPressLabel() {
        Instant from = Instant.now();
        repository.saveEntries("logs/ua-php-test.gz", List.of(
                entryWithUaAndUri(UA_CHROME_WINDOWS, "/page.php"),
                entryWithUaAndUri(UA_CHROME_WINDOWS, "/page.php"),
                entryWithUaAndUri(UA_CHROME_WINDOWS, "/other.php"),
                entryWithUaAndUri(UA_CHROME_WINDOWS, "/index.html")
        ));

        List<NameResultTypeCount> result = dashboardService.uaUrlsByResultType(
                "Chrome / Windows", from, Instant.now().plusSeconds(5), 10);

        var names = result.stream().map(NameResultTypeCount::name).toList();
        assertFalse(names.contains("/page.php"), "individual .php URLs must not appear");
        assertFalse(names.contains("/other.php"), "individual .php URLs must not appear");
        assertTrue(names.contains("Security scans"), "Security scans label must be present");
        var phpWpCount = result.stream().filter(n -> "Security scans".equals(n.name())).mapToLong(NameResultTypeCount::total).sum();
        assertEquals(3, phpWpCount);
    }

    @Test
    void uaUrlsByResultType_aggregatesWpUrlsUnderPhpWordPressLabel() {
        Instant from = Instant.now();
        repository.saveEntries("logs/ua-wp-test.gz", List.of(
                entryWithUaAndUri(UA_CHROME_WINDOWS, "/wp-login.php"),    // matches /wp-% → Security scans
                entryWithUaAndUri(UA_CHROME_WINDOWS, "/wp-admin.php"),
                entryWithUaAndUri(UA_CHROME_WINDOWS, "/wp-content/themes/style"),
                entryWithUaAndUri(UA_CHROME_WINDOWS, "//wp-login.php"),   // matches //wp-% → also Security scans
                entryWithUaAndUri(UA_CHROME_WINDOWS, "//wp-admin/"),
                entryWithUaAndUri(UA_CHROME_WINDOWS, "/index.html")
        ));

        List<NameResultTypeCount> result = dashboardService.uaUrlsByResultType(
                "Chrome / Windows", from, Instant.now().plusSeconds(5), 10);

        var names = result.stream().map(NameResultTypeCount::name).toList();
        assertFalse(names.contains("/wp-login.php"), "individual /wp- URLs must not appear");
        assertFalse(names.contains("/wp-admin.php"), "individual /wp- URLs must not appear");
        assertFalse(names.contains("/wp-content/themes/style"), "individual /wp- URLs must not appear");
        assertFalse(names.contains("//wp-login.php"), "individual //wp- URLs must not appear");
        assertFalse(names.contains("//wp-admin/"), "individual //wp- URLs must not appear");
        assertTrue(names.contains("Security scans"), "Security scans label must be present");
        var phpWpCount = result.stream().filter(n -> "Security scans".equals(n.name())).mapToLong(NameResultTypeCount::total).sum();
        assertEquals(5, phpWpCount);
    }

    @Test
    void uaUrlsByResultType_aggregatesNewWordPressPatternsUnderPhpWordPressLabel() {
        Instant from = Instant.now();
        repository.saveEntries("logs/ua-wp-new-test.gz", List.of(
                entryWithUaAndUri(UA_CHROME_WINDOWS, "/wordpress/page"),    // /wordpress/% → Security scans
                entryWithUaAndUri(UA_CHROME_WINDOWS, "/wordpress/admin"),
                entryWithUaAndUri(UA_CHROME_WINDOWS, "/wp/api"),            // /wp/% → Security scans
                entryWithUaAndUri(UA_CHROME_WINDOWS, "/page.php7"),         // .php7 → Security scans
                entryWithUaAndUri(UA_CHROME_WINDOWS, "/PAGE.PHP7"),         // case-insensitive → Security scans
                entryWithUaAndUri(UA_CHROME_WINDOWS, "/index.html")
        ));

        List<NameResultTypeCount> result = dashboardService.uaUrlsByResultType(
                "Chrome / Windows", from, Instant.now().plusSeconds(5), 10);

        var names = result.stream().map(NameResultTypeCount::name).toList();
        assertTrue(names.contains("Security scans"), "Security scans label must be present");
        var phpWpCount = result.stream().filter(n -> "Security scans".equals(n.name())).mapToLong(NameResultTypeCount::total).sum();
        assertEquals(5, phpWpCount);

        assertTrue(names.contains("/index.html"));
    }

    @Test
    void uaUrlsByResultType_securityExtensionsMatchedAndExcludesRespected() {
        Instant from = Instant.now();
        repository.saveEntries("logs/ua-sec-ext-test.gz", List.of(
                entryWithUaAndUri(UA_CHROME_WINDOWS, "/data.json"),          // .json → Security scans
                entryWithUaAndUri(UA_CHROME_WINDOWS, "/Config.YAML"),        // case-insensitive
                entryWithUaAndUri(UA_CHROME_WINDOWS, "/ci.yml"),
                entryWithUaAndUri(UA_CHROME_WINDOWS, "/credentials.csv"),
                entryWithUaAndUri(UA_CHROME_WINDOWS, "/.idea/workspace.xml"),
                entryWithUaAndUri(UA_CHROME_WINDOWS, "/.htaccess"),
                entryWithUaAndUri(UA_CHROME_WINDOWS, "/blogs.json"),         // excluded
                entryWithUaAndUri(UA_CHROME_WINDOWS, "/about/data/blogs.json"), // excluded
                entryWithUaAndUri(UA_CHROME_WINDOWS, "/about/data/pages.json"), // excluded
                entryWithUaAndUri(UA_CHROME_WINDOWS, "/sitemap.xml")         // excluded
        ));

        List<NameResultTypeCount> result = dashboardService.uaUrlsByResultType(
                "Chrome / Windows", from, Instant.now().plusSeconds(5), 20);

        long scans = result.stream().filter(n -> "Security scans".equals(n.name()))
                .mapToLong(NameResultTypeCount::total).sum();
        assertEquals(6, scans);
        var names = result.stream().map(NameResultTypeCount::name).toList();
        assertTrue(names.contains("/blogs.json"));
        assertTrue(names.contains("/about/data/pages.json"));
        assertTrue(names.contains("/sitemap.xml"));
    }

    @Test
    void uaRequestsPerDay_countsPerResultType() {
        Instant from = Instant.now();
        repository.saveEntries("logs/ua-rpd-test.gz", List.of(
                entryWithUaAndResultType(UA_CHROME_WINDOWS, "Hit"),
                entryWithUaAndResultType(UA_CHROME_WINDOWS, "Hit"),
                entryWithUaAndResultType(UA_CHROME_WINDOWS, "Miss"),
                entryWithUaAndResultType(UA_FIREFOX_LINUX,  "Hit")  // different UA — must not count
        ));

        List<DailyResultTypeCount> result = dashboardService.uaRequestsPerDay(
                "Chrome / Windows", from, Instant.now().plusSeconds(5));

        assertFalse(result.isEmpty());
        DailyResultTypeCount today = result.getLast();
        assertEquals(2, today.hit());
        assertEquals(1, today.miss());
        assertEquals(0, today.error());
    }

    @Test
    void countryClientCounts_countsFeedsAndSearchBotsForServedRequestsInCountry() {
        Instant from = Instant.now();
        repository.saveEntries("logs/country-client-counts-test.gz", List.of(
                entryWithCountryAndUriAndResultType("FR", "/feed.xml", "Hit"),
                entryWithCountryAndUriAndResultType("FR", "/rss.xml", "Miss"),
                entryWithCountryAndUriAndResultType("FR", "/feed.xml", "Error"),   // not served
                entryWithCountryAndUriAndResultType("US", "/feed.xml", "Hit"),     // other country
                entryWithUaAndCountryAndResultType(UA_GOOGLEBOT, "FR", "Hit")
        ));

        var counts = dashboardService.countryClientCounts("FR", from, Instant.now().plusSeconds(5));

        assertEquals(2, counts.feeds());
        assertEquals(1, counts.searchBots());
        assertEquals(0, counts.fediverse());
    }

    @Test
    void countryClientCounts_fediverseExcludesPingPaths() {
        Instant from = Instant.now();
        repository.saveEntries("logs/country-client-counts-pings-test.gz", fediPingEntries("FR"));

        var counts = dashboardService.countryClientCounts("FR", from, Instant.now().plusSeconds(5));

        assertEquals(1, counts.fediverse(), "only the post fetch counts — the ping paths are excluded");
    }

    @Test
    void humanTrafficStats_excludesWebpDownloadsFromCounts() {
        Instant from = Instant.now();
        repository.saveEntries("logs/human-traffic-webp-test.gz", List.of(
                entryWithUaAndUri(UA_CHROME_WINDOWS, "/"),                // human evidence (page hit)
                entryWithUaAndUri(UA_CHROME_WINDOWS, "/css/main.css"),    // human evidence (stylesheet)
                entryWithUaAndUri(UA_CHROME_WINDOWS, SVG_HUMAN_BADGE),    // human evidence (badge svg)
                entryWithUaAndUri(UA_CHROME_WINDOWS, "/hero.webp"),
                entryWithUaAndUri(UA_CHROME_WINDOWS, "/hero.webp")
        ));

        HumanTrafficStats stats = dashboardService.humanTrafficStats(
                UA_CHROME_WINDOWS, from, Instant.now().plusSeconds(5));

        assertEquals(3, stats.totalRequests(), "webp downloads must not count toward total requests");
        assertEquals(3, stats.humanRequests(), "webp downloads must not count toward human requests either");
    }

    @Test
    void asnHumanTrafficStats_countsHumanPairsOfThatAsnOnly() {
        Instant from = Instant.now();
        repository.saveEntries("logs/asn-human-traffic-test.gz", List.of(
                entryWithAsnUaAndUri("24940", "1.2.3.4", UA_CHROME_WINDOWS, "/"),               // human evidence (page hit)
                entryWithAsnUaAndUri("24940", "1.2.3.4", UA_CHROME_WINDOWS, "/css/main.css"),   // human evidence (stylesheet)
                entryWithAsnUaAndUri("24940", "1.2.3.4", UA_CHROME_WINDOWS, SVG_HUMAN_BADGE),   // human evidence (badge svg)
                entryWithAsnUaAndUri("24940", "5.6.7.8", "TestAgent/1.0", "/index.html"),       // no evidence: not human
                entryWithAsnUaAndUri("16276", "9.9.9.9", UA_CHROME_WINDOWS, "/")                // other ASN (another IP)
        ));

        HumanTrafficStats stats = dashboardService.asnHumanTrafficStats(
                "24940", from, Instant.now().plusSeconds(5));

        assertEquals(4, stats.totalRequests());
        assertEquals(3, stats.humanRequests());
    }

    @Test
    void topUrlsByResultType_aggregatesPhpAndWordPress() {
        Instant from = Instant.now();
        repository.saveEntries("logs/urls-split-grouping-test.gz", List.of(
                entryWithUri("/index.html"),
                entryWithUri("/index.html"),
                entryWithUri("/page.php"),
                entryWithUri("/other.php"),
                entryWithUri("/wp-login.php"),
                entryWithUri("/wp-content/themes/style"),
                entryWithUri("//wp-admin/")      // //wp-% also maps to Security scans
        ));

        var result = dashboardService.topUrlsByResultType(from, Instant.now().plusSeconds(5), 10);

        var names = result.stream().map(r -> r.name()).toList();
        assertTrue(names.contains("/index.html"));
        assertTrue(names.contains("Security scans"));
        assertFalse(names.contains("/page.php"));
        assertFalse(names.contains("/wp-login.php"));
        assertFalse(names.contains("//wp-admin/"));
        var phpWpTotal = result.stream().filter(r -> "Security scans".equals(r.name()))
                .mapToLong(r -> r.hit() + r.miss() + r.function() + r.error()).sum();
        assertEquals(5, phpWpTotal);
    }

    private CloudFrontLogEntry makeEntry(Instant ts, String edgeLocation, String ip, String uriStem, String referer, String ua, String country, String resultType) {
        return makeEntry(ts, edgeLocation, ip, uriStem, referer, ua, country, 200, resultType);
    }

    private CloudFrontLogEntry makeEntry(Instant ts, String edgeLocation, String ip, String uriStem, String referer, String ua, String country, int status, String resultType) {
        return new CloudFrontLogEntry(
                ts, edgeLocation, ip, "GET",
                uriStem, status,
                referer, ua,
                resultType,
                resultType, resultType,
                null, country, null
        );
    }

    private CloudFrontLogEntry entryWithUaAndCountryAndResultType(String ua, String country, String resultType) {
        return makeEntry(Instant.now(), "SFO53-P7", "1.2.3.4", "/index.html", null, ua, country, resultType);
    }

    private CloudFrontLogEntry entryWithUaAndCountry(String ua, String country) {
        return makeEntry(Instant.now(), "SFO53-P7", "1.2.3.4", "/index.html", null, ua, country, "Hit");
    }

    private CloudFrontLogEntry entryWithUaAndUri(String ua, String uriStem) {
        return makeEntry(Instant.now(), "SFO53-P7", "1.2.3.4", uriStem, null, ua, "US", "Hit");
    }

    private CloudFrontLogEntry entry(String edgeLocation) {
        return makeEntry(Instant.now(), edgeLocation, "1.2.3.4", "/index.html", null, "TestAgent/1.0", "US", "Hit");
    }

    private CloudFrontLogEntry entryWithResultType(String resultType) {
        return makeEntry(Instant.now(), "SFO53-P7", "1.2.3.4", "/index.html", null, "TestAgent/1.0", "US", resultType);
    }

    private CloudFrontLogEntry entryWithUri(String uriStem) {
        return makeEntry(Instant.now(), "SFO53-P7", "1.2.3.4", uriStem, null, "TestAgent/1.0", "US", "Hit");
    }

    private CloudFrontLogEntry entryWithCountryAndUriAndResultType(String country, String uriStem, String resultType) {
        return makeEntry(Instant.now(), "SFO53-P7", "1.2.3.4", uriStem, null, "TestAgent/1.0", country, resultType);
    }

    private CloudFrontLogEntry entryWithCountryAndResultType(String country, String resultType) {
        return makeEntry(Instant.now(), "SFO53-P7", "1.2.3.4", "/index.html", null, "TestAgent/1.0", country, resultType);
    }

    private CloudFrontLogEntry entryWithUriAndResultType(String uriStem, String resultType) {
        return makeEntry(Instant.now(), "SFO53-P7", "1.2.3.4", uriStem, null, "TestAgent/1.0", "US", resultType);
    }

    // The Fediverse rows shared by the ping-exclusion tests: the three FEDIVERSE_PING_PATHS ping
    // paths plus one real fetch (a post). Tests add their own control row where one is asserted.
    private List<CloudFrontLogEntry> fediPingEntries(String country) {
        return List.of(
                makeEntry(Instant.now(), "SFO53-P7", "1.2.3.4", "/", null, UA_FEDI_MASTODON, country, "Hit"),
                makeEntry(Instant.now(), "SFO53-P7", "1.2.3.4", "/index.html", null, UA_FEDI_MASTODON, country, "Hit"),
                makeEntry(Instant.now(), "SFO53-P7", "1.2.3.4", "/apple-touch-icon.png", null, UA_FEDI_MASTODON, country, "Hit"),
                makeEntry(Instant.now(), "SFO53-P7", "1.2.3.4", "/@user/101/", null, UA_FEDI_MASTODON, country, "Hit"));
    }

    // --- url-detail integration tests ---

    @Test
    void urlMatchingUriStems_singleUrl_returnsOnlyStem() {
        Instant from = Instant.now();
        repository.saveEntries("logs/url-stems-single-test.gz", List.of(
                entryWithUri("/index.html"),
                entryWithUri("/index.html"),
                entryWithUri("/about.html")   // different stem — must not appear
        ));

        List<NameResultTypeCount> result = dashboardService.urlMatchingUriStems("/index.html", from, Instant.now().plusSeconds(5));

        assertEquals(1, result.size());
        assertEquals("/index.html", result.getFirst().name());
        assertEquals(2, result.getFirst().total());
    }

    @Test
    void urlMatchingUriStems_phpWordPressGroup_aggregatesPhpStems() {
        Instant from = Instant.now();
        repository.saveEntries("logs/url-stems-php-test.gz", List.of(
                entryWithUri("/page.php"),
                entryWithUri("/page.php"),
                entryWithUri("/other.php"),
                entryWithUri("/index.html")   // not Security scans — must not appear
        ));

        List<NameResultTypeCount> result = dashboardService.urlMatchingUriStems("Security scans", from, Instant.now().plusSeconds(5));

        var names = result.stream().map(NameResultTypeCount::name).toList();
        assertTrue(names.contains("/page.php"));
        assertTrue(names.contains("/other.php"));
        assertFalse(names.contains("/index.html"));
        long total = result.stream().mapToLong(NameResultTypeCount::total).sum();
        assertEquals(3, total);
    }

    @Test
    void urlMatchingUriStems_phpWordPressGroup_aggregatesWpStems() {
        Instant from = Instant.now();
        repository.saveEntries("logs/url-stems-wp-test.gz", List.of(
                entryWithUri("/wp-login.php"),
                entryWithUri("/wp-content/themes/style"),
                entryWithUri("//wp-admin/"),
                entryWithUri("/index.html")   // not Security scans — must not appear
        ));

        List<NameResultTypeCount> result = dashboardService.urlMatchingUriStems("Security scans", from, Instant.now().plusSeconds(5));

        var names = result.stream().map(NameResultTypeCount::name).toList();
        assertTrue(names.contains("/wp-login.php"));
        assertTrue(names.contains("/wp-content/themes/style"));
        assertTrue(names.contains("//wp-admin/"));
        assertFalse(names.contains("/index.html"));
    }

    @Test
    void urlTopCountriesByResultType_singleUrl_filtersToStem() {
        Instant from = Instant.now();
        repository.saveEntries("logs/url-countries-test.gz", List.of(
                entryWithCountryAndUriAndResultType("FR", "/index.html", "Hit"),
                entryWithCountryAndUriAndResultType("FR", "/index.html", "Hit"),
                entryWithCountryAndUriAndResultType("US", "/index.html", "Miss"),
                entryWithCountryAndUriAndResultType("FR", "/about.html", "Hit")  // different stem
        ));

        var result = dashboardService.urlTopCountriesByResultType("/index.html", from, Instant.now().plusSeconds(5), 10);

        var fr = result.stream().filter(r -> "FR".equals(r.code())).findFirst().orElseThrow();
        assertEquals(2, fr.hit());
        var us = result.stream().filter(r -> "US".equals(r.code())).findFirst().orElseThrow();
        assertEquals(1, us.miss());
        // /about.html entry must not inflate FR count
        assertEquals(2, fr.hit() + fr.miss() + fr.function() + fr.error());
    }

    @Test
    void urlTopUserAgentsByResultType_phpWordPressGroup_aggregatesAllPhpStems() {
        Instant from = Instant.now();
        repository.saveEntries("logs/url-ua-php-test.gz", List.of(
                entryWithUaAndUri(UA_CHROME_WINDOWS, "/page.php"),
                entryWithUaAndUri(UA_CHROME_WINDOWS, "/other.php"),
                entryWithUaAndUri(UA_FIREFOX_LINUX,  "/page.php"),
                entryWithUaAndUri(UA_CHROME_WINDOWS, "/index.html")  // not Security scans
        ));

        var result = dashboardService.urlTopUserAgentsByResultType("Security scans", from, Instant.now().plusSeconds(5), 10);

        var chrome = result.stream().filter(r -> "Chrome / Windows".equals(r.name())).findFirst().orElseThrow();
        assertEquals(2, chrome.hit());
        var firefox = result.stream().filter(r -> "Firefox / Linux".equals(r.name())).findFirst().orElseThrow();
        assertEquals(1, firefox.hit());
        // /index.html must not contribute
        long total = result.stream().mapToLong(r -> r.hit() + r.miss() + r.function() + r.error()).sum();
        assertEquals(3, total);
    }

    @Test
    void urlRequestsPerDay_singleUrl_countsPerResultType() {
        Instant from = Instant.now();
        repository.saveEntries("logs/url-rpd-test.gz", List.of(
                entryWithUriAndResultType("/index.html", "Hit"),
                entryWithUriAndResultType("/index.html", "Hit"),
                entryWithUriAndResultType("/index.html", "Miss"),
                entryWithUriAndResultType("/about.html", "Hit")  // different stem — must not count
        ));

        List<DailyResultTypeCount> result = dashboardService.urlRequestsPerDay(
                "/index.html", from, Instant.now().plusSeconds(5));

        assertFalse(result.isEmpty());
        DailyResultTypeCount today = result.getLast();
        assertEquals(2, today.hit());
        assertEquals(1, today.miss());
        assertEquals(0, today.error());
    }

    private CloudFrontLogEntry entryWithAsnUaAndUri(String asn, String clientIp, String ua, String uriStem) {
        return new CloudFrontLogEntry(
                Instant.now(), "SFO53-P7", clientIp, "GET",
                uriStem, 200,
                null, ua,
                "Hit", "Hit", "Hit",
                null, "US", asn
        );
    }

    private CloudFrontLogEntry entryWithAsnUaUriAndResultType(String asn, String ua, String uriStem, String resultType) {
        return new CloudFrontLogEntry(
                Instant.now(), "SFO53-P7", "1.2.3.4", "GET",
                uriStem, 200,
                null, ua,
                resultType,
                resultType, resultType,
                null, "US", asn
        );
    }

    private CloudFrontLogEntry entryWithAsnAndResultType(String asn, String resultType) {
        return new CloudFrontLogEntry(
                Instant.now(), "SFO53-P7", "1.2.3.4", "GET",
                "/index.html", 200,
                null, "TestAgent/1.0",
                resultType,
                resultType, resultType,
                null, "US", asn
        );
    }

    private CloudFrontLogEntry entryWithUaAndResultType(String ua, String resultType) {
        return new CloudFrontLogEntry(
                Instant.now(), "SFO53-P7", "1.2.3.4", "GET",
                "/index.html", 200,
                null, ua,
                resultType,
                resultType, resultType,
                null, "US", null
        );
    }

    private CloudFrontLogEntry entryWithReferer(String referer) {
        return makeEntry(Instant.now(), "SFO53-P7", "1.2.3.4", "/index.html", referer, "TestAgent/1.0", "US", "Hit");
    }

    // --- requestsByUserAgent integration tests ---

    private static final String UA_BOT = "Googlebot/2.1 (compatible)";

    @Test
    void requestsByUserAgent_filtersToExactUserAgent() {
        Instant from = Instant.now();
        repository.saveEntries("logs/bot-ua-filter-test.gz", List.of(
                entryWithUaAndResultType(UA_BOT,          "Hit"),
                entryWithUaAndResultType(UA_BOT,          "Miss"),
                entryWithUaAndResultType(UA_CHROME_WINDOWS, "Hit")  // different UA — must not appear
        ));

        var result = dashboardService.requestsByUserAgent(UA_BOT, from, Instant.now().plusSeconds(5));

        assertEquals(2, result.size());
        assertTrue(result.stream().allMatch(r -> r.clientIp() != null));
        assertTrue(result.stream().allMatch(r -> r.uriStem() != null));
        assertTrue(result.stream().anyMatch(r -> "Hit".equals(r.resultType())));
        assertTrue(result.stream().anyMatch(r -> "Miss".equals(r.resultType())));
    }

    @Test
    void requestsByUserAgent_classifiesFunctionTypesAsFiltered() {
        Instant from = Instant.now();
        repository.saveEntries("logs/bot-ua-filtered-test.gz", List.of(
                entryWithUaAndResultType(UA_BOT, "Hit"),
                entryWithUaAndResultType(UA_BOT, "FunctionGeneratedResponse"),
                entryWithUaAndResultType(UA_BOT, "FunctionExecutionError"),
                entryWithUaAndResultType(UA_BOT, "FunctionThrottledError")
        ));

        var result = dashboardService.requestsByUserAgent(UA_BOT, from, Instant.now().plusSeconds(5));

        assertEquals(4, result.size());
        assertEquals(1, result.stream().filter(r -> "Hit".equals(r.resultType())).count());
        assertEquals(3, result.stream().filter(r -> "Filtered".equals(r.resultType())).count());
        assertTrue(result.stream().noneMatch(r -> r.resultType().startsWith("Function")));
    }

    @Test
    void requestsByUserAgent_returnsEmptyWhenNoneMatch() {
        Instant from = Instant.now();
        repository.saveEntries("logs/bot-ua-empty-test.gz", List.of(
                entryWithUaAndResultType(UA_CHROME_WINDOWS, "Hit")
        ));

        var result = dashboardService.requestsByUserAgent(UA_BOT, from, Instant.now().plusSeconds(5));

        assertTrue(result.isEmpty());
    }

    @Test
    void requestsByUserAgent_breaksSameSecondTiesByInsertionOrder() {
        // CloudFront logs have only second-resolution timestamps, so requests within
        // the same second share an identical timestamp value and must fall back to
        // insertion order (id) to stay in their real chronological order.
        Instant from = Instant.now();
        Instant sameSecond = Instant.now().plusSeconds(1);
        repository.saveEntries("logs/bot-ua-tie-test.gz", List.of(
                makeEntry(sameSecond, "SFO53-P7", "1.2.3.4", "/first",  null, UA_BOT, "US", "Hit"),
                makeEntry(sameSecond, "SFO53-P7", "1.2.3.4", "/second", null, UA_BOT, "US", "Hit"),
                makeEntry(sameSecond, "SFO53-P7", "1.2.3.4", "/third",  null, UA_BOT, "US", "Hit")
        ));

        var result = dashboardService.requestsByUserAgent(UA_BOT, from, Instant.now().plusSeconds(5));

        assertEquals(List.of("/third", "/second", "/first"),
                result.stream().map(BotUaRequest::uriStem).toList());
    }

    @Test
    void requestsByUserAgent_mapsAsnNameAndCategoryFromAsnInfo() {
        Instant from = Instant.now();
        asnInfoRepository.replaceAll(List.of(new AsnInfo("24940", "HETZNER-AS", "Hetzner Online GmbH", "DE", "hosting")));
        repository.saveEntries("logs/bot-ua-asn-name-test.gz", List.of(
                entryWithAsnAndResultType("24940", "Hit"),
                entryWithAsnAndResultType(null, "Hit")  // legacy row without asn — name/category stay null
        ));

        var result = dashboardService.requestsByUserAgent("TestAgent/1.0", from, Instant.now().plusSeconds(5));

        assertEquals(2, result.size());
        assertTrue(result.stream().anyMatch(r -> "24940".equals(r.asn()) && "Hetzner Online GmbH".equals(r.asnName()) && "hosting".equals(r.asnCategory())));
        assertTrue(result.stream().anyMatch(r -> r.asn() == null && r.asnName() == null && r.asnCategory() == null));
    }

    @Test
    void requestsPerDayByUserAgent_filtersToExactUserAgent() {
        Instant from = Instant.now();
        repository.saveEntries("logs/ua-requests-rpd-test.gz", List.of(
                entryWithUaAndResultType(UA_BOT, "Hit"),
                entryWithUaAndResultType(UA_BOT, "Hit"),
                entryWithUaAndResultType(UA_BOT, "Miss"),
                entryWithUaAndResultType(UA_CHROME_WINDOWS, "Hit")  // different UA — must not count
        ));

        List<DailyResultTypeCount> result = dashboardService.requestsPerDayByUserAgent(
                UA_BOT, from, Instant.now().plusSeconds(5));

        assertFalse(result.isEmpty());
        DailyResultTypeCount today = result.getLast();
        assertEquals(2, today.hit());
        assertEquals(1, today.miss());
        assertEquals(0, today.error());
    }

    @Test
    void topSearchAiAndOtherBots_splitKnownBotsByGroup() {
        Instant from = Instant.now();
        repository.saveEntries("logs/top-bots-test.gz", List.of(
                entryWithUaAndResultType(UA_GOOGLEBOT, "Hit"),
                entryWithUaAndResultType(UA_GOOGLEBOT, "Hit"),
                entryWithUaAndResultType("ClaudeBot/1.0", "Error"),       // AI Bots
                entryWithUaAndResultType("AhrefsBot/7.0", "Miss"),        // Other Bots
                entryWithUaAndResultType(UA_CHROME_WINDOWS, "Hit")  // browser — not a bot group, excluded
        ));
        Instant to = Instant.now().plusSeconds(5);

        var search = dashboardService.topSearchBots(from, to, 10);
        var ai = dashboardService.topAiBots(from, to, 10);
        var other = dashboardService.topOtherBots(from, to, 10);

        assertEquals(List.of("Googlebot"), search.stream().map(r -> r.name()).toList());
        assertEquals(2, search.getFirst().hit());
        assertEquals(List.of("ClaudeBot"), ai.stream().map(r -> r.name()).toList());
        assertEquals(1, ai.getFirst().error());
        assertEquals(List.of("AhrefsBot"), other.stream().map(r -> r.name()).toList());
    }

    @Test
    void uaGroupCounts_groupsByConfiguredGroups() {
        Instant from = Instant.now();
        repository.saveEntries("logs/ua-groups-test.gz", List.of(
                entryWithUaAndResultType(UA_CHROME_WINDOWS, "Hit"),  // → Browsers (Chrome / Windows)
                entryWithUaAndResultType(UA_CHROME_WINDOWS, "Hit"),  // → Browsers
                entryWithUaAndResultType(UA_FIREFOX_LINUX,  "Miss"), // → Browsers (Firefox / Linux)
                entryWithUaAndResultType(UA_CHROME_WINDOWS, "Error"), // excluded (Error result type)
                entryWithUaAndResultType(UA_CHROME_WINDOWS, "FunctionGeneratedResponse"), // excluded (Filtered)
                entryWithUaAndResultType("ClaudeBot/1.0",   "Hit"),  // → AI Bots (ua_name = "ClaudeBot")
                entryWithUaAndResultType(null,              "Hit")   // excluded (ua_name = "(no user agent)")
        ));

        var result = dashboardService.uaGroupCounts(from, Instant.now().plusSeconds(5));

        assertFalse(result.isEmpty());
        var browsers = result.stream().filter(r -> "Browsers".equals(r.name())).findFirst().orElseThrow();
        assertEquals(3, browsers.count());

        var aiBots = result.stream().filter(r -> "AI Bots".equals(r.name())).findFirst().orElseThrow();
        assertEquals(1, aiBots.count());

        // "(no user agent)" must be excluded entirely
        assertTrue(result.stream().noneMatch(r -> "Other".equals(r.name())));

        // sorted by count DESC
        assertTrue(result.get(0).count() >= result.get(result.size() - 1).count());
    }

    @Test
    void uaGroupCounts_excludesFediversePingPaths() {
        Instant from = Instant.now();
        var entries = new ArrayList<>(fediPingEntries("US"));
        entries.add(entryWithUaAndUri(UA_CHROME_WINDOWS, "/"));
        repository.saveEntries("logs/ua-groups-fedi-pings-test.gz", entries);

        var result = dashboardService.uaGroupCounts(from, Instant.now().plusSeconds(5));

        var fediverse = result.stream().filter(r -> "Fediverse".equals(r.name())).findFirst().orElseThrow();
        assertEquals(1, fediverse.count(), "only the post fetch counts — the ping paths are excluded");

        var browsers = result.stream().filter(r -> "Browsers".equals(r.name())).findFirst().orElseThrow();
        assertEquals(1, browsers.count(), "other groups on a ping path are unaffected");
    }

    @Test
    void platformCounts_countsOnlyHitAndMiss() {
        Instant from = Instant.now();
        repository.saveEntries("logs/platform-counts-test.gz", List.of(
                entryWithUaAndResultType(UA_CHROME_WINDOWS, "Hit"),   // → Windows
                entryWithUaAndResultType(UA_CHROME_WINDOWS, "Miss"),  // → Windows
                entryWithUaAndResultType(UA_FIREFOX_LINUX,  "Hit"),   // → Linux
                entryWithUaAndResultType(UA_CHROME_WINDOWS, "Error"), // excluded (Error result type)
                entryWithUaAndResultType(UA_CHROME_WINDOWS, "FunctionGeneratedResponse") // excluded (Filtered)
        ));

        var result = dashboardService.platformCounts(from, Instant.now().plusSeconds(5));

        var windows = result.stream().filter(r -> "Windows".equals(r.name())).findFirst().orElseThrow();
        assertEquals(2, windows.count());

        var linux = result.stream().filter(r -> "Linux".equals(r.name())).findFirst().orElseThrow();
        assertEquals(1, linux.count());
    }

    @Test
    void topReferers_normalizesSearchEngines() {
        Instant from = Instant.now();
        repository.saveEntries("logs/referers-search-test.gz", List.of(
                entryWithReferer("https://www.google.com/search?q=test"),
                entryWithReferer("https://www.google.com/search?q=other"),
                entryWithReferer("https://google.fr/search?q=test"),
                entryWithReferer("www.google.com/search?q=schemeless"),          // schemeless Google
                entryWithReferer("https://search.google.com/search?q=test"),     // google subdomain
                entryWithReferer("https://www.facebook.com/page"),
                entryWithReferer("https://www.babelio.com/livres/test"),
                entryWithReferer("https://www.qwant.com/?q=test"),
                entryWithReferer("https://www.duckduckgo.com/?q=test"),
                entryWithReferer("https://www.duckduckgo.com/?q=other"),
                entryWithReferer("https://www.bing.com/search?q=test"),
                entryWithReferer("https://fr.search.yahoo.com/search?p=test"),
                entryWithReferer("https://search.yahoo.com/search?p=other"),
                entryWithReferer("https://external.com/page")
        ));

        var result = dashboardService.topReferers(from, Instant.now().plusSeconds(5), 10);
        var map = result.stream().collect(java.util.stream.Collectors.toMap(NameCount::name, NameCount::count));

        assertEquals(5L, map.get("Google"), "all google.* referers including schemeless and subdomains must be grouped");
        assertFalse(map.containsKey("search.google.com"), "google subdomains must not surface as their own referer");
        assertEquals(1L, map.get("Facebook"));
        assertEquals(1L, map.get("Babelio"));
        assertEquals(1L, map.get("Bing"));
        assertEquals(1L, map.get("Qwant"));
        assertEquals(2L, map.get("DuckDuckGo"));
        assertEquals(2L, map.get("Yahoo"), "all *.search.yahoo.com must be grouped");
        assertTrue(map.containsKey("external.com"), "unknown referers are grouped by hostname");
    }

    @Test
    void topReferers_excludesSelfReferersAndNulls() {
        Instant from = Instant.now();
        repository.saveEntries("logs/referers-test.gz", List.of(
                entryWithReferer("https://external.com/page"),
                entryWithReferer("https://external.com/page"),
                entryWithReferer("https://other.org/"),
                entryWithReferer(null),                                          // null — excluded
                entryWithReferer("https://post-tenebras-lire.net/some-post"),    // https self with path — excluded
                entryWithReferer("http://post-tenebras-lire.net/some-post"),     // http self with path — excluded
                entryWithReferer("https://post-tenebras-lire.net"),               // https self bare domain — excluded
                entryWithReferer("post-tenebras-lire.net")                        // no-scheme self — excluded
        ));

        var result = dashboardService.topReferers(from, Instant.now().plusSeconds(5), 10);

        var names = result.stream().map(NameCount::name).toList();
        assertTrue(names.contains("external.com"), "unknown referers are grouped by hostname");
        assertTrue(names.contains("other.org"), "unknown referers are grouped by hostname");
        assertFalse(names.contains("https://post-tenebras-lire.net/some-post"), "https self must be excluded");
        assertFalse(names.contains("http://post-tenebras-lire.net/some-post"),  "http self must be excluded");
        assertFalse(names.contains("https://post-tenebras-lire.net"),           "bare domain self must be excluded");
        assertFalse(names.contains("post-tenebras-lire.net"),                   "no-scheme self must be excluded");
        assertFalse(names.stream().anyMatch(n -> n == null), "null referers must be excluded");
        var extCount = result.stream()
                .filter(n -> "external.com".equals(n.name()))
                .mapToLong(NameCount::count).sum();
        assertEquals(2, extCount);
    }

    @Test
    void countryResultTypes_countsPerType() {
        Instant from = Instant.now();
        repository.saveEntries("logs/country-rt-test2.gz", List.of(
                entryWithUaAndCountryAndResultType(UA_CHROME_WINDOWS, "FR", "Hit"),
                entryWithUaAndCountryAndResultType(UA_CHROME_WINDOWS, "FR", "Hit"),
                entryWithUaAndCountryAndResultType(UA_CHROME_WINDOWS, "FR", "Miss"),
                entryWithUaAndCountryAndResultType(UA_CHROME_WINDOWS, "FR", "FunctionGeneratedResponse"),
                entryWithUaAndCountryAndResultType(UA_CHROME_WINDOWS, "FR", "FunctionExecutionError"),
                entryWithUaAndCountryAndResultType(UA_CHROME_WINDOWS, "US", "Hit")
        ));
        var result = dashboardService.countryResultTypes("FR", from, Instant.now().plusSeconds(5));
        assertEquals(2, result.stream().filter(n -> "Hit".equals(n.name())).findFirst().orElseThrow().count());
        assertEquals(1, result.stream().filter(n -> "Miss".equals(n.name())).findFirst().orElseThrow().count());
        assertEquals(2, result.stream().filter(n -> "Filtered".equals(n.name())).findFirst().orElseThrow().count());
        assertTrue(result.stream().noneMatch(n -> n.name().startsWith("Function") && !"Filtered".equals(n.name())));
    }

    @Test
    void countryRequestsPerDay_countsPerResultType() {
        Instant from = Instant.now();
        repository.saveEntries("logs/country-rpd-test2.gz", List.of(
                entryWithUaAndCountryAndResultType(UA_CHROME_WINDOWS, "FR", "Hit"),
                entryWithUaAndCountryAndResultType(UA_CHROME_WINDOWS, "FR", "Hit"),
                entryWithUaAndCountryAndResultType(UA_CHROME_WINDOWS, "FR", "Miss"),
                entryWithUaAndCountryAndResultType(UA_CHROME_WINDOWS, "US", "Hit")
        ));
        var result = dashboardService.countryRequestsPerDay("FR", from, Instant.now().plusSeconds(5));
        assertFalse(result.isEmpty());
        var today = result.getLast();
        assertEquals(2, today.hit());
        assertEquals(1, today.miss());
        assertEquals(0, today.error());
    }

    @Test
    void uaRawUserAgents_groupsByRawUaString() {
        Instant from = Instant.now();
        repository.saveEntries("logs/ua-raw-test.gz", List.of(
                entryWithUaAndResultType(UA_CHROME_WINDOWS, "Hit"),
                entryWithUaAndResultType(UA_CHROME_WINDOWS, "Miss"),
                entryWithUaAndResultType(UA_FIREFOX_LINUX, "Hit")
        ));
        var result = dashboardService.uaRawUserAgents("Chrome / Windows", from, Instant.now().plusSeconds(5));
        assertFalse(result.isEmpty());
        var chrome = result.stream().filter(r -> UA_CHROME_WINDOWS.equals(r.name())).findFirst().orElseThrow();
        assertEquals(1, chrome.hit());
        assertEquals(1, chrome.miss());
        assertTrue(result.stream().noneMatch(r -> UA_FIREFOX_LINUX.equals(r.name())));
    }

    @Test
    void uaHumanTrafficByUserAgent_computesPerRawUaStringPercentage() {
        // Two distinct raw UA strings that both classify to ua_name "Chrome / Windows".
        String uaChromeV1 = UA_CHROME_WINDOWS;
        String uaChromeV2 = UA_CHROME_WINDOWS.replace("120.0.0.0", "119.0.0.0");
        Instant from = Instant.now();
        repository.saveEntries("logs/ua-human-by-raw-ua-test.gz", List.of(
                entryAt(Instant.now(), "1.2.3.4", uaChromeV1, "/"),               // human evidence (page hit)
                entryAt(Instant.now(), "1.2.3.4", uaChromeV1, "/css/main.css"),   // human evidence (stylesheet)
                entryAt(Instant.now(), "1.2.3.4", uaChromeV1, SVG_HUMAN_BADGE),   // human evidence (badge svg)
                entryAt(Instant.now(), "5.6.7.8", uaChromeV2, "/api/data")        // no human evidence
        ));

        List<NameHumanTrafficStats> result = dashboardService.uaHumanTrafficByUserAgent(
                "Chrome / Windows", from, Instant.now().plusSeconds(5));

        var v1 = result.stream().filter(r -> uaChromeV1.equals(r.name())).findFirst().orElseThrow();
        assertEquals(3, v1.totalRequests());
        assertEquals(3, v1.humanRequests());
        assertEquals(100.0, v1.percentage());

        var v2 = result.stream().filter(r -> uaChromeV2.equals(r.name())).findFirst().orElseThrow();
        assertEquals(1, v2.totalRequests());
        assertEquals(0, v2.humanRequests());
        assertEquals(0.0, v2.percentage());
    }

    // Future time bases keep these datasets out of other tests' [now, now+5s] query windows.
    @Test
    void browserRequestsPerDay_countsServedRequestsPerBrowserAndDay() {
        Instant day1 = Instant.now().plus(510, ChronoUnit.DAYS).truncatedTo(ChronoUnit.DAYS);
        Instant day2 = day1.plus(1, ChronoUnit.DAYS);
        repository.saveEntries("logs/browser-per-day-test.gz", List.of(
                makeEntry(day1, "SFO53-P7", "1.1.1.1", "/", null, UA_CHROME_WINDOWS, "US", "Hit"),
                makeEntry(day1, "SFO53-P7", "1.1.1.2", "/", null, UA_CHROME_MACOS, "US", "Hit"),
                makeEntry(day1, "SFO53-P7", "1.1.1.3", "/", null, UA_FIREFOX_LINUX, "US", "Miss"),
                makeEntry(day2, "SFO53-P7", "1.1.1.4", "/", null, UA_EDGE_WINDOWS, "US", "Hit"),
                // Not served — dropped from the timeline.
                makeEntry(day1, "SFO53-P7", "1.1.1.5", "/", null, UA_CHROME_WINDOWS, "US", "Error")
        ));

        var result = dashboardService.browserRequestsPerDay(day1.minusSeconds(5), day2.plusSeconds(5));
        var dayOne = day1.atZone(ZoneOffset.UTC).toLocalDate();
        var dayTwo = day2.atZone(ZoneOffset.UTC).toLocalDate();

        assertEquals(3, result.size());
        assertTrue(result.contains(new DailyNameCount(dayOne, "Chrome", 2)));
        assertTrue(result.contains(new DailyNameCount(dayOne, "Firefox", 1)));
        assertTrue(result.contains(new DailyNameCount(dayTwo, "Edge", 1)));
    }

    // Future time bases keep these datasets out of other tests' [now, now+5s] query windows.
    @Test
    void browserRequestsByDeviceType_splitsServedTrafficIntoMobileAndDesktop() {
        Instant base = Instant.now().plus(530, ChronoUnit.DAYS);
        repository.saveEntries("logs/browser-device-type-test.gz", List.of(
                entryAt(base, "1.1.1.1", UA_CHROME_ANDROID, "/"),
                entryAt(base, "1.1.1.2", UA_SAFARI_IPHONE, "/"),
                entryAt(base, "1.1.1.3", UA_CHROME_WINDOWS, "/"),
                // Not served — dropped from the split.
                makeEntry(base, "SFO53-P7", "1.1.1.4", "/", null, UA_EDGE_MACOS, "US", "Error")
        ));

        var result = dashboardService.browserRequestsByDeviceType(base.minusSeconds(5), base.plusSeconds(5));

        // Counts stay distinct so the ORDER BY count DESC result is deterministic.
        assertEquals(List.of(new NameCount("Mobile", 2), new NameCount("Desktop", 1)), result);
    }

    // Future time bases keep these datasets out of other tests' [now, now+5s] query windows.
    @Test
    void browserConfigFetches_flagsOnlyBrowserGroupOnConfigFiles() {
        Instant base = Instant.now().plus(400, ChronoUnit.DAYS);
        repository.saveEntries("logs/browser-config-test.gz", List.of(
                entryAt(base,                "1.1.1.1", UA_CHROME_WINDOWS, "/robots.txt"),
                entryAt(base.plusSeconds(1), "1.1.1.1", UA_CHROME_WINDOWS, "/robots.txt"),
                entryAt(base.plusSeconds(2), "1.1.1.1", UA_CHROME_WINDOWS, "/robots.txt"),
                entryAt(base.plusSeconds(3), "1.1.1.1", UA_CHROME_WINDOWS, "/ads.txt"),
                entryAt(base.plusSeconds(4), "1.1.1.1", UA_CHROME_WINDOWS, "/sitemap.xml"),
                entryAt(base.plusSeconds(5), "1.1.1.1", UA_CHROME_WINDOWS, "/humans.txt"),
                entryAt(base.plusSeconds(6), "1.1.1.1", UA_CHROME_WINDOWS, "/security.txt"),
                entryAt(base.plusSeconds(7), "1.1.1.1", UA_CHROME_WINDOWS, "/.well-known/security.txt"),
                entryAt(base.plusSeconds(14), "1.1.1.1", UA_CHROME_WINDOWS, "/llms.txt"),
                entryAt(base.plusSeconds(15), "1.1.1.1", UA_CHROME_WINDOWS, "/ai.txt"),
                entryAt(base.plusSeconds(10), "2.2.2.2", UA_CLAUDEBOT,      "/robots.txt"),  // bot group — excluded
                entryAt(base.plusSeconds(11), "1.1.1.1", UA_CHROME_WINDOWS, "/index.html"),  // other content request
                entryAt(base.plusSeconds(12), "3.3.3.3", UA_FIREFOX_LINUX,  "/index.html")   // never fetched config — excluded
        ));

        var result = dashboardService.browserConfigFetches(base.minusSeconds(1), base.plus(1, ChronoUnit.HOURS), 10);

        assertEquals(1, result.size());
        assertEquals(UA_CHROME_WINDOWS, result.getFirst().name());
        assertEquals(10, result.getFirst().total());
        assertEquals(1, result.getFirst().otherRequests());
    }

    @Test
    void browserConfigFetches_ordersByOtherRequestsDescending() {
        Instant base = Instant.now().plus(402, ChronoUnit.DAYS);
        List<CloudFrontLogEntry> entries = new ArrayList<>(List.of(
                entryAt(base, "1.1.1.1", UA_CHROME_WINDOWS, "/robots.txt"),
                entryAt(base.plusSeconds(1), "2.2.2.2", UA_FIREFOX_LINUX, "/robots.txt")
        ));
        for (int i = 0; i < 5; i++) {
            entries.add(entryAt(base.plusSeconds(2 + i), "1.1.1.1", UA_CHROME_WINDOWS, "/index.html"));
        }
        repository.saveEntries("logs/browser-config-order-test.gz", entries);

        var result = dashboardService.browserConfigFetches(base.minusSeconds(1), base.plus(1, ChronoUnit.HOURS), 10);

        assertEquals(2, result.size());
        assertEquals(UA_CHROME_WINDOWS, result.get(0).name());
        assertEquals(5, result.get(0).otherRequests());
        assertEquals(UA_FIREFOX_LINUX, result.get(1).name());
        assertEquals(0, result.get(1).otherRequests());
    }

    private List<NameResultTypeCount> trafficCategories(Instant from, Instant to) {
        return dashboardService.trafficCategories("", List.of(), from, to, false);
    }

    @Test
    void trafficCategories_classifiesPairsIntoThreeCategories() {
        Instant base = Instant.now().plus(100, ChronoUnit.DAYS);
        repository.saveEntries("logs/traffic-categories-test.gz", List.of(
                makeEntry(base.plusSeconds(1), "SFO53-P7", "1.2.3.4", "/", null, UA_CHROME_WINDOWS, "US", "Hit"),
                makeEntry(base.plusSeconds(2), "SFO53-P7", "1.2.3.4", "/css/main.css", null, UA_CHROME_WINDOWS, "US", "Hit"),
                makeEntry(base.plusSeconds(3), "SFO53-P7", "1.2.3.4", SVG_HUMAN_BADGE, null, UA_CHROME_WINDOWS, "US", "Hit"),
                makeEntry(base.plusSeconds(4), "SFO53-P7", "1.2.3.4", "/about.html", null, UA_CHROME_WINDOWS, "US", "Hit"),
                makeEntry(base.plusSeconds(5), "SFO53-P7", "2.3.4.5", "/robots.txt", null, UA_GOOGLEBOT, "US", "Hit"),
                makeEntry(base.plusSeconds(6), "SFO53-P7", "2.3.4.5", "/index.html", null, UA_GOOGLEBOT, "US", "Hit"),
                makeEntry(base.plusSeconds(7), "SFO53-P7", "3.4.5.6", "/index.html", null, UA_FIREFOX_LINUX, "US", "Hit")
        ));

        var result = trafficCategories(base, base.plusSeconds(10));

        assertEquals(3, result.size());

        var human = result.stream().filter(r -> "Probable human".equals(r.name())).findFirst().orElseThrow();
        assertEquals(4, human.hit());

        var bot = result.stream().filter(r -> "Declared bots".equals(r.name())).findFirst().orElseThrow();
        assertEquals(2, bot.hit());

        var other = result.stream().filter(r -> "Other".equals(r.name())).findFirst().orElseThrow();
        assertEquals(1, other.hit());
    }

    @Test
    void trafficCategories_requiresSvgBadgeAsHumanEvidence() {
        Instant base = Instant.now().plus(100, ChronoUnit.DAYS);
        repository.saveEntries("logs/traffic-categories-images-test.gz", List.of(
                // Pair A: requests "/" + /css/main.css + the svg badge → svg badge present → Probable human
                makeEntry(base.plusSeconds(1), "SFO53-P7", "1.1.1.1", "/", null, UA_CHROME_WINDOWS, "US", "Hit"),
                makeEntry(base.plusSeconds(2), "SFO53-P7", "1.1.1.1", "/css/main.css", null, UA_CHROME_WINDOWS, "US", "Hit"),
                makeEntry(base.plusSeconds(3), "SFO53-P7", "1.1.1.1", SVG_HUMAN_BADGE, null, UA_CHROME_WINDOWS, "US", "Hit"),
                // Pair B: requests "/" + /css/main.css only, no svg badge → not enough (scrapers fetch css) → Other
                makeEntry(base.plusSeconds(4), "SFO53-P7", "2.2.2.2", "/", null, UA_FIREFOX_LINUX, "US", "Hit"),
                makeEntry(base.plusSeconds(5), "SFO53-P7", "2.2.2.2", "/css/main.css", null, UA_FIREFOX_LINUX, "US", "Hit"),
                // Pair C: requests "/" + the svg badge only, no css (cached stylesheet) → Probable human
                makeEntry(base.plusSeconds(6), "SFO53-P7", "3.3.3.3", "/", null, UA_EDGE_WINDOWS, "US", "Hit"),
                makeEntry(base.plusSeconds(7), "SFO53-P7", "3.3.3.3", SVG_HUMAN_BADGE, null, UA_EDGE_WINDOWS, "US", "Hit"),
                // Pair D: requests "/" + an arbitrary image, neither evidence file → Other
                makeEntry(base.plusSeconds(8), "SFO53-P7", "4.4.4.4", "/", null, UA_CHROME_MACOS, "US", "Hit"),
                makeEntry(base.plusSeconds(9), "SFO53-P7", "4.4.4.4", "/photo.avif", null, UA_CHROME_MACOS, "US", "Hit"),
                // Pair E: requests "/" + only /robots.txt → Declared bots
                makeEntry(base.plusSeconds(10), "SFO53-P7", "5.5.5.5", "/", null, UA_CLAUDEBOT, "US", "Hit"),
                makeEntry(base.plusSeconds(11), "SFO53-P7", "5.5.5.5", "/robots.txt", null, UA_CLAUDEBOT, "US", "Hit")
        ));

        var result = trafficCategories(base, base.plusSeconds(15));

        var names = result.stream().map(r -> r.name()).toList();
        assertTrue(names.contains("Probable human"));
        assertTrue(names.contains("Declared bots"));
        assertTrue(names.contains("Other"));

        var probableHuman = result.stream().filter(r -> "Probable human".equals(r.name())).findFirst().orElseThrow();
        assertEquals(5, probableHuman.hit()); // Pair A (3) + Pair C (2)

        var declaredBots = result.stream().filter(r -> "Declared bots".equals(r.name())).findFirst().orElseThrow();
        assertEquals(2, declaredBots.hit());

        var other = result.stream().filter(r -> "Other".equals(r.name())).findFirst().orElseThrow();
        assertEquals(4, other.hit()); // Pair B (2) + Pair D (2)
    }

    @Test
    void trafficCategories_evidenceMustBeHitOrMiss() {
        Instant base = Instant.now().plus(100, ChronoUnit.DAYS);
        repository.saveEntries("logs/traffic-categories-error-evidence-test.gz", List.of(
                // "/" is only ever an Error and /css/main.css is only ever a FunctionGeneratedResponse →
                // neither counts as Hit/Miss evidence, so the pair is not "Probable human".
                makeEntry(base.plusSeconds(1), "SFO53-P7", "1.1.1.1", "/", null, UA_CHROME_WINDOWS, "US", "Error"),
                makeEntry(base.plusSeconds(2), "SFO53-P7", "1.1.1.1", "/css/main.css", null, UA_CHROME_WINDOWS, "US", "FunctionGeneratedResponse")
        ));

        var result = trafficCategories(base, base.plusSeconds(10));

        assertFalse(result.stream().anyMatch(r -> "Probable human".equals(r.name())));
    }

    @Test
    void trafficCategories_probableHumanWinsOverDeclaredBots() {
        // Pair with "/" + /css/main.css + the svg badge + "/robots.txt" → Probable human (higher priority, wins)
        Instant base = Instant.now().plus(100, ChronoUnit.DAYS);
        repository.saveEntries("logs/traffic-categories-js-test.gz", List.of(
                makeEntry(base.plusSeconds(1), "SFO53-P7", "1.1.1.1", "/", null, UA_CLAUDEBOT, "US", "Hit"),
                makeEntry(base.plusSeconds(2), "SFO53-P7", "1.1.1.1", "/robots.txt", null, UA_CLAUDEBOT, "US", "Hit"),
                makeEntry(base.plusSeconds(3), "SFO53-P7", "1.1.1.1", "/css/main.css", null, UA_CLAUDEBOT, "US", "Hit"),
                makeEntry(base.plusSeconds(4), "SFO53-P7", "1.1.1.1", SVG_HUMAN_BADGE, null, UA_CLAUDEBOT, "US", "Hit")
        ));

        var result = trafficCategories(base, base.plusSeconds(10));

        var names = result.stream().map(r -> r.name()).toList();
        assertTrue(names.contains("Probable human"));
        assertFalse(names.contains("Declared bots"));
    }

    @Test
    void trafficCategories_feedRequestsClassifyPairAsFeeds() {
        Instant base = Instant.now().plus(100, ChronoUnit.DAYS);
        repository.saveEntries("logs/traffic-categories-feed-test.gz", List.of(
                // Pair otherwise qualifying as "Probable human" also fetches /feed.xml — the whole
                // pair (all 3 hits) is reclassified as "Feeds" instead.
                makeEntry(base.plusSeconds(1), "SFO53-P7", "1.1.1.1", "/", null, UA_CHROME_WINDOWS, "US", "Hit"),
                makeEntry(base.plusSeconds(2), "SFO53-P7", "1.1.1.1", "/logo.png", null, UA_CHROME_WINDOWS, "US", "Hit"),
                makeEntry(base.plusSeconds(3), "SFO53-P7", "1.1.1.1", "/feed.xml", null, UA_CHROME_WINDOWS, "US", "Hit"),
                // Pair fetching /rss.xml alone is also classified as "Feeds".
                makeEntry(base.plusSeconds(4), "SFO53-P7", "2.2.2.2", "/rss.xml", null, UA_FIREFOX_LINUX, "US", "Hit")
        ));

        var result = trafficCategories(base, base.plusSeconds(10));

        assertFalse(result.stream().anyMatch(r -> "Probable human".equals(r.name())));

        var feeds = result.stream().filter(r -> "Feeds".equals(r.name())).findFirst().orElseThrow();
        assertEquals(4, feeds.hit());
    }

    @Test
    void trafficCategories_securityProbeClassifiesPairAsSecurityInsteadOfOther() {
        Instant base = Instant.now().plus(100, ChronoUnit.DAYS);
        repository.saveEntries("logs/traffic-categories-security-test.gz", List.of(
                // Pair only probes a security-flagged uri (/wp-login.php matches the "/wp-%" pattern) —
                // would otherwise fall into "Other".
                makeEntry(base.plusSeconds(1), "SFO53-P7", "1.1.1.1", "/wp-login.php", null, UA_CHROME_WINDOWS, "US", "Hit"),
                // Pair otherwise qualifying as "Probable human" (and having fetched /robots.txt) also
                // probes /.env — the whole pair is reclassified as "Security", not "Probable human".
                makeEntry(base.plusSeconds(2), "SFO53-P7", "2.2.2.2", "/", null, UA_FIREFOX_LINUX, "US", "Hit"),
                makeEntry(base.plusSeconds(3), "SFO53-P7", "2.2.2.2", "/css/main.css", null, UA_FIREFOX_LINUX, "US", "Hit"),
                makeEntry(base.plusSeconds(4), "SFO53-P7", "2.2.2.2", "/robots.txt", null, UA_FIREFOX_LINUX, "US", "Hit"),
                makeEntry(base.plusSeconds(5), "SFO53-P7", "2.2.2.2", "/.env", null, UA_FIREFOX_LINUX, "US", "Hit")
        ));

        var result = trafficCategories(base, base.plusSeconds(10));

        assertFalse(result.stream().anyMatch(r -> "Other".equals(r.name())));
        assertFalse(result.stream().anyMatch(r -> "Probable human".equals(r.name())));
        assertFalse(result.stream().anyMatch(r -> "Declared bots".equals(r.name())));

        var security = result.stream().filter(r -> "Security".equals(r.name())).findFirst().orElseThrow();
        assertEquals(5, security.hit());
    }

    private CloudFrontLogEntry entryAt(Instant ts, String ip, String ua, String uri) {
        return makeEntry(ts, "SFO53-P7", ip, uri, null, ua, "US", "Hit");
    }

    @Test
    void humanTopUserAgentsByResultType_excludesFediverseLinkPreviewFetches() {
        Instant base = Instant.now().plus(210, ChronoUnit.DAYS);
        repository.saveEntries("logs/human-fedi-test.gz", List.of(
                entryAt(base, "2.2.2.2", UA_FEDI_MASTODON, "/@user/101/"),
                entryAt(base.plusSeconds(1), "2.2.2.2", UA_FEDI_MASTODON, SVG_HUMAN_BADGE)
        ));

        var result = dashboardService.humanTopUserAgentsByResultType(
                base.minusSeconds(10), base.plus(2, ChronoUnit.HOURS), 10);

        assertTrue(result.stream().noneMatch(r -> "Fediverse".equals(r.name())),
                "Fediverse fetches are server behaviour, not human visits");
    }

    @Test
    void humanTopUserAgentsByResultType_countsPageRequestCorroboratedBySvgWithinOneHour() {
        Instant base = Instant.now().plus(200, ChronoUnit.DAYS);
        repository.saveEntries("logs/human-window-test.gz", List.of(
                entryAt(base, "1.1.1.1", UA_CHROME_WINDOWS, "/"),
                entryAt(base.plus(30, ChronoUnit.MINUTES), "1.1.1.1", UA_CHROME_WINDOWS, "/css/main.css"),
                entryAt(base.plus(45, ChronoUnit.MINUTES), "1.1.1.1", UA_CHROME_WINDOWS, SVG_HUMAN_BADGE),
                // Not a page (doesn't end in '/') — must not be counted even though the pair qualifies.
                entryAt(base, "1.1.1.1", UA_CHROME_WINDOWS, "/about.html")
        ));

        var result = dashboardService.humanTopUserAgentsByResultType(
                base.minusSeconds(10), base.plus(2, ChronoUnit.HOURS), 10);

        var chrome = result.stream().filter(r -> "Chrome / Windows".equals(r.name())).findFirst().orElseThrow();
        assertEquals(1, chrome.hit());
    }

    @Test
    void humanTopUserAgentsByResultType_excludesPageWhenSvgOutsideOneHourWindow() {
        Instant base = Instant.now().plus(200, ChronoUnit.DAYS);
        repository.saveEntries("logs/human-window-miss-test.gz", List.of(
                entryAt(base, "2.2.2.2", UA_FIREFOX_LINUX, "/"),
                entryAt(base.plus(1, ChronoUnit.MINUTES), "2.2.2.2", UA_FIREFOX_LINUX, "/css/main.css"),
                entryAt(base.plus(61, ChronoUnit.MINUTES), "2.2.2.2", UA_FIREFOX_LINUX, SVG_HUMAN_BADGE)
        ));

        var result = dashboardService.humanTopUserAgentsByResultType(
                base.minusSeconds(10), base.plus(2, ChronoUnit.HOURS), 10);

        assertFalse(result.stream().anyMatch(r -> "Firefox / Linux".equals(r.name())));
    }

    @Test
    void humanTopUserAgentsByResultType_excludesNonServedPageOrSvg() {
        Instant base = Instant.now().plus(200, ChronoUnit.DAYS);
        repository.saveEntries("logs/human-not-served-test.gz", List.of(
                // page served, svg only an Error → no evidence
                entryAt(base, "19.19.19.19", UA_CHROME_MACOS, "/"),
                makeEntry(base.plusSeconds(5), "SFO53-P7", "19.19.19.19", SVG_HUMAN_BADGE, null, UA_CHROME_MACOS, "US", "Error"),
                // svg served, page only an Error → page not counted
                makeEntry(base, "SFO53-P7", "20.20.20.20", "/", null, UA_FIREFOX_LINUX, "US", "Error"),
                entryAt(base.plusSeconds(5), "20.20.20.20", UA_FIREFOX_LINUX, SVG_HUMAN_BADGE)
        ));

        var result = dashboardService.humanTopUserAgentsByResultType(
                base.minusSeconds(10), base.plus(2, ChronoUnit.HOURS), 10);

        assertFalse(result.stream().anyMatch(r -> "Chrome / macOS".equals(r.name())));
        assertFalse(result.stream().anyMatch(r -> "Firefox / Linux".equals(r.name())));
    }

    @Test
    void humanTopUserAgentsByResultType_countsPageWhenAnyAssetsSvgIsRequested() {
        Instant base = Instant.now().plus(200, ChronoUnit.DAYS);
        repository.saveEntries("logs/human-other-svg-test.gz", List.of(
                entryAt(base, "18.18.18.18", UA_CHROME_MACOS, "/"),
                entryAt(base.plus(1, ChronoUnit.MINUTES), "18.18.18.18", UA_CHROME_MACOS, "/assets/svgs/tag.svg")
        ));

        var result = dashboardService.humanTopUserAgentsByResultType(
                base.minusSeconds(10), base.plus(2, ChronoUnit.HOURS), 10);

        assertTrue(result.stream().anyMatch(r -> "Chrome / macOS".equals(r.name())));
    }

    @Test
    void humanTopUserAgentsByResultType_excludesPageWhenOnlyFaviconIsRequested() {
        Instant base = Instant.now().plus(210, ChronoUnit.DAYS);
        repository.saveEntries("logs/human-favicon-test.gz", List.of(
                entryAt(base, "19.19.19.19", UA_CHROME_MACOS, "/"),
                entryAt(base.plus(1, ChronoUnit.MINUTES), "19.19.19.19", UA_CHROME_MACOS, "/favicon.ico")
        ));

        var result = dashboardService.humanTopUserAgentsByResultType(
                base.minusSeconds(10), base.plus(2, ChronoUnit.HOURS), 10);

        assertFalse(result.stream().anyMatch(r -> "Chrome / macOS".equals(r.name())));
    }

    @Test
    void humanTopUserAgentsByResultType_countsPageWhenAppleTouchIconIsRequested() {
        Instant base = Instant.now().plus(220, ChronoUnit.DAYS);
        repository.saveEntries("logs/human-apple-icon-test.gz", List.of(
                entryAt(base, "20.20.20.20", UA_CHROME_MACOS, "/"),
                entryAt(base.plus(1, ChronoUnit.MINUTES), "20.20.20.20", UA_CHROME_MACOS, "/apple-touch-icon.png")
        ));

        var result = dashboardService.humanTopUserAgentsByResultType(
                base.minusSeconds(10), base.plus(2, ChronoUnit.HOURS), 10);

        assertTrue(result.stream().anyMatch(r -> "Chrome / macOS".equals(r.name())));
    }

    @Test
    void humanTopUserAgentsByResultType_excludesPageWhenSvgBadgeMissing() {
        Instant base = Instant.now().plus(200, ChronoUnit.DAYS);
        repository.saveEntries("logs/human-svg-missing-test.gz", List.of(
                // css is present within the window, but the svg badge is never requested at all —
                // the svg badge is the only required evidence, so css alone (scrapers fetch it) must not count.
                entryAt(base, "13.13.13.13", UA_CHROME_MACOS, "/"),
                entryAt(base.plus(1, ChronoUnit.MINUTES), "13.13.13.13", UA_CHROME_MACOS, "/css/main.css")
        ));

        var result = dashboardService.humanTopUserAgentsByResultType(
                base.minusSeconds(10), base.plus(2, ChronoUnit.HOURS), 10);

        assertFalse(result.stream().anyMatch(r -> "Chrome / macOS".equals(r.name())));
    }

    @Test
    void humanTopUserAgentsByResultType_excludesKnownBotUserAgents() {
        Instant base = Instant.now().plus(200, ChronoUnit.DAYS);
        repository.saveEntries("logs/human-bot-exclusion-test.gz", List.of(
                entryAt(base, "3.3.3.3", UA_CLAUDEBOT, "/"),
                entryAt(base.plus(1, ChronoUnit.MINUTES), "3.3.3.3", UA_CLAUDEBOT, "/css/main.css"),
                entryAt(base.plus(1, ChronoUnit.MINUTES), "3.3.3.3", UA_CLAUDEBOT, SVG_HUMAN_BADGE)
        ));

        var result = dashboardService.humanTopUserAgentsByResultType(
                base.minusSeconds(10), base.plus(2, ChronoUnit.HOURS), 10);

        assertFalse(result.stream().anyMatch(r -> UA_CLAUDEBOT.equals(r.name())));
    }

    @Test
    void humanTopCountriesByResultType_excludesKnownBots() {
        Instant base = Instant.now().plus(200, ChronoUnit.DAYS);
        repository.saveEntries("logs/human-countries-test.gz", List.of(
                makeEntry(base, "SFO53-P7", "4.4.4.4", "/", null, UA_CHROME_WINDOWS, "FR", "Hit"),
                makeEntry(base.plus(1, ChronoUnit.MINUTES), "SFO53-P7", "4.4.4.4", "/css/main.css", null, UA_CHROME_WINDOWS, "FR", "Hit"),
                makeEntry(base.plus(1, ChronoUnit.MINUTES), "SFO53-P7", "4.4.4.4", SVG_HUMAN_BADGE, null, UA_CHROME_WINDOWS, "FR", "Hit"),
                makeEntry(base, "SFO53-P7", "5.5.5.5", "/", null, UA_GOOGLEBOT, "US", "Hit"),
                makeEntry(base.plus(1, ChronoUnit.MINUTES), "SFO53-P7", "5.5.5.5", "/css/main.css", null, UA_GOOGLEBOT, "US", "Hit"),
                makeEntry(base.plus(1, ChronoUnit.MINUTES), "SFO53-P7", "5.5.5.5", SVG_HUMAN_BADGE, null, UA_GOOGLEBOT, "US", "Hit")
        ));

        var result = dashboardService.humanTopCountriesByResultType(
                base.minusSeconds(10), base.plus(2, ChronoUnit.HOURS), 10);

        var codes = result.stream().map(CountryResultTypeCount::code).toList();
        assertTrue(codes.contains("FR"));
        assertFalse(codes.contains("US"));
    }

    @Test
    void humanTopUrlsByResultType_countsOnlyQualifyingPageUrls() {
        Instant base = Instant.now().plus(200, ChronoUnit.DAYS);
        repository.saveEntries("logs/human-urls-test.gz", List.of(
                entryAt(base, "6.6.6.6", UA_CHROME_WINDOWS, "/blog/"),
                entryAt(base.plus(1, ChronoUnit.MINUTES), "6.6.6.6", UA_CHROME_WINDOWS, "/css/main.css"),
                entryAt(base.plus(1, ChronoUnit.MINUTES), "6.6.6.6", UA_CHROME_WINDOWS, SVG_HUMAN_BADGE),
                entryAt(base, "7.7.7.7", UA_CLAUDEBOT, "/other/"),
                entryAt(base.plus(1, ChronoUnit.MINUTES), "7.7.7.7", UA_CLAUDEBOT, "/css/main.css")
        ));

        var names = dashboardService.humanTopUrlsByResultType(
                base.minusSeconds(10), base.plus(2, ChronoUnit.HOURS), 10)
                .stream().map(NameResultTypeCount::name).toList();

        assertTrue(names.contains("/blog/"));
        assertFalse(names.contains("/other/"));
    }

    @Test
    void humanTopReferers_countsOnlyQualifyingPageRequests() {
        Instant base = Instant.now().plus(200, ChronoUnit.DAYS);
        repository.saveEntries("logs/human-referers-test.gz", List.of(
                makeEntry(base, "SFO53-P7", "8.8.8.8", "/", "https://example.com/x", UA_CHROME_WINDOWS, "US", "Hit"),
                makeEntry(base.plus(1, ChronoUnit.MINUTES), "SFO53-P7", "8.8.8.8", "/css/main.css", null, UA_CHROME_WINDOWS, "US", "Hit"),
                makeEntry(base.plus(1, ChronoUnit.MINUTES), "SFO53-P7", "8.8.8.8", SVG_HUMAN_BADGE, null, UA_CHROME_WINDOWS, "US", "Hit"),
                makeEntry(base, "SFO53-P7", "9.9.9.1", "/", "https://bot-source.com/y", UA_CLAUDEBOT, "US", "Hit"),
                makeEntry(base.plus(1, ChronoUnit.MINUTES), "SFO53-P7", "9.9.9.1", "/css/main.css", null, UA_CLAUDEBOT, "US", "Hit")
        ));

        var names = dashboardService.humanTopReferers(
                base.minusSeconds(10), base.plus(2, ChronoUnit.HOURS), 10)
                .stream().map(NameCount::name).toList();

        assertTrue(names.contains("example.com"));
        assertFalse(names.contains("bot-source.com"));
    }

    @Test
    void humanRequestsPerDay_countsOnlyQualifyingPageRequests() {
        Instant base = Instant.now().plus(200, ChronoUnit.DAYS);
        repository.saveEntries("logs/human-per-day-test.gz", List.of(
                entryAt(base, "10.10.10.10", UA_CHROME_WINDOWS, "/"),
                entryAt(base.plus(1, ChronoUnit.MINUTES), "10.10.10.10", UA_CHROME_WINDOWS, "/css/main.css"),
                entryAt(base.plus(1, ChronoUnit.MINUTES), "10.10.10.10", UA_CHROME_WINDOWS, SVG_HUMAN_BADGE),
                entryAt(base, "11.11.11.11", UA_CLAUDEBOT, "/"),
                entryAt(base.plus(1, ChronoUnit.MINUTES), "11.11.11.11", UA_CLAUDEBOT, "/css/main.css")
        ));

        var result = dashboardService.humanRequestsPerDay(base.minusSeconds(10), base.plus(2, ChronoUnit.HOURS));

        long totalHits = result.stream().mapToLong(DailyResultTypeCount::hit).sum();
        assertEquals(1, totalHits);
    }

    @Test
    void humanCount_countsDistinctIpUserAgentPairs() {
        Instant base = Instant.now().plus(300, ChronoUnit.DAYS);
        repository.saveEntries("logs/human-count-test.gz", List.of(
                entryAt(base, "15.15.15.15", UA_CHROME_WINDOWS, "/"),
                entryAt(base.plus(10, ChronoUnit.SECONDS), "15.15.15.15", UA_CHROME_WINDOWS, "/page/"),
                entryAt(base.plus(1, ChronoUnit.MINUTES), "15.15.15.15", UA_CHROME_WINDOWS, "/css/main.css"),
                entryAt(base.plus(1, ChronoUnit.MINUTES), "15.15.15.15", UA_CHROME_WINDOWS, SVG_HUMAN_BADGE),
                entryAt(base, "16.16.16.16", UA_CHROME_WINDOWS, "/"),
                entryAt(base.plus(1, ChronoUnit.MINUTES), "16.16.16.16", UA_CHROME_WINDOWS, "/css/main.css"),
                entryAt(base.plus(1, ChronoUnit.MINUTES), "16.16.16.16", UA_CHROME_WINDOWS, SVG_HUMAN_BADGE),
                entryAt(base, "17.17.17.17", UA_CLAUDEBOT, "/"),
                entryAt(base.plus(1, ChronoUnit.MINUTES), "17.17.17.17", UA_CLAUDEBOT, "/css/main.css"),
                entryAt(base.plus(1, ChronoUnit.MINUTES), "17.17.17.17", UA_CLAUDEBOT, SVG_HUMAN_BADGE)
        ));

        assertEquals(2, dashboardService.humanCount(base.minusSeconds(10), base.plus(2, ChronoUnit.HOURS)));
    }

    // UA string matching no static_ua pattern and none of Chrome/Firefox/Edge/Safari — classified "Unknown".
    private static final String UA_UNCLASSIFIED = "SomeUnknownClient/9.9";

    @Test
    void unknownUaRequests_returnsOnlyQualifyingRequestsWithUnknownUa() {
        Instant base = Instant.now().plus(200, ChronoUnit.DAYS);
        repository.saveEntries("logs/human-unknown-ua-test.gz", List.of(
                entryAt(base, "12.12.12.12", UA_UNCLASSIFIED, "/"),
                entryAt(base.plus(1, ChronoUnit.MINUTES), "12.12.12.12", UA_UNCLASSIFIED, "/css/main.css"),
                entryAt(base.plus(1, ChronoUnit.MINUTES), "12.12.12.12", UA_UNCLASSIFIED, SVG_HUMAN_BADGE),
                // Known browser UA — must not appear even though it also qualifies as human.
                entryAt(base, "13.13.13.14", UA_CHROME_WINDOWS, "/"),
                entryAt(base.plus(1, ChronoUnit.MINUTES), "13.13.13.14", UA_CHROME_WINDOWS, "/css/main.css"),
                entryAt(base.plus(1, ChronoUnit.MINUTES), "13.13.13.14", UA_CHROME_WINDOWS, SVG_HUMAN_BADGE)
        ));

        var result = dashboardService.unknownUaRequests(base.minusSeconds(10), base.plus(2, ChronoUnit.HOURS), 10);

        assertEquals(1, result.size());
        var req = result.getFirst();
        assertEquals(UA_UNCLASSIFIED, req.userAgent());
        assertEquals("/", req.uriStem());
        assertEquals(1, req.hit());
        assertEquals(0, req.miss());
        assertEquals(0, req.function());
        assertEquals(0, req.error());
    }

    @Test
    void unknownUaRequests_excludesUnknownUaWhenHumanEvidenceMissing() {
        Instant base = Instant.now().plus(200, ChronoUnit.DAYS);
        repository.saveEntries("logs/human-unknown-ua-no-evidence-test.gz", List.of(
                // No /css/main.css or svg badge fetched — must not qualify as human.
                entryAt(base, "14.14.14.14", UA_UNCLASSIFIED, "/")
        ));

        var result = dashboardService.unknownUaRequests(base.minusSeconds(10), base.plus(2, ChronoUnit.HOURS), 10);

        assertTrue(result.isEmpty());
    }

    @Test
    void identityShiftingIps_findsIpsClaimingMultipleBotIdentities() {
        Instant from = Instant.now();
        repository.saveEntries("logs/identity-shift-test.gz", List.of(
                makeEntry(Instant.now(), "SFO53-P7", "9.9.9.9", "/feed.xml",  null, UA_GOOGLEBOT, "US", "Hit"),
                makeEntry(Instant.now(), "SFO53-P7", "9.9.9.9", "/hero.webp", null, UA_CLAUDEBOT, "US", "FunctionGeneratedResponse"),
                // single bot identity — must not appear
                makeEntry(Instant.now(), "SFO53-P7", "1.2.3.4", "/index.html", null, UA_GOOGLEBOT, "US", "Hit")
        ));

        var result = dashboardService.identityShiftingIps(from, Instant.now().plusSeconds(5), 10, 10, 10);

        assertEquals(1, result.size());
        var shift = result.getFirst();
        assertEquals("9.9.9.9", shift.ip());
        assertEquals(2, shift.userAgents().size());
        assertTrue(shift.userAgents().stream().anyMatch(u -> UA_GOOGLEBOT.equals(u.name())));
        assertTrue(shift.userAgents().stream().anyMatch(u -> UA_CLAUDEBOT.equals(u.name())));
        var hero = shift.urls().stream().filter(u -> "/hero.webp".equals(u.name())).findFirst().orElseThrow();
        assertEquals(1, hero.function());
        assertEquals(List.of(UA_CLAUDEBOT), hero.userAgents());

        var feed = shift.urls().stream().filter(u -> "/feed.xml".equals(u.name())).findFirst().orElseThrow();
        assertEquals(1, feed.hit());
        assertEquals(List.of(UA_GOOGLEBOT), feed.userAgents());
    }

    @Test
    void identityShiftingIps_ignoresIpsWithOnlyOneBotIdentity() {
        Instant from = Instant.now();
        repository.saveEntries("logs/identity-shift-single-test.gz", List.of(
                makeEntry(Instant.now(), "SFO53-P7", "5.5.5.5", "/",      null, UA_GOOGLEBOT, "US", "Hit"),
                makeEntry(Instant.now(), "SFO53-P7", "5.5.5.5", "/about", null, UA_GOOGLEBOT, "US", "Hit")
        ));

        var result = dashboardService.identityShiftingIps(from, Instant.now().plusSeconds(5), 10, 10, 10);

        assertTrue(result.isEmpty());
    }

    @Test
    void socialNetworkRequests_classifiesByUaAndByRefererDomain() {
        Instant from = Instant.now();
        repository.saveEntries("logs/social-networks-test.gz", List.of(
                makeEntry(Instant.now(), "SFO53-P7", "1.1.1.1", "/article/", null,
                        "facebookexternalhit/1.1", "US", "Hit"),
                makeEntry(Instant.now(), "SFO53-P7", "2.2.2.2", "/shared/", "https://www.facebook.com/some/post",
                        "Mozilla/5.0 (real browser)", "US", "Miss"),
                makeEntry(Instant.now(), "SFO53-P7", "3.3.3.3", "/toot/", null,
                        "http.rb/5.1.1 (Mastodon/4.2.17; +https://mastodon.example.org/)", "US", "RefreshHit"),
                // the home page is polled by every fediverse instance — too noisy to list
                makeEntry(Instant.now(), "SFO53-P7", "3.3.3.4", "/", null,
                        "http.rb/5.1.1 (Mastodon/4.2.17; +https://mastodon.example.org/)", "US", "Hit"),
                makeEntry(Instant.now(), "SFO53-P7", "4.4.4.4", "/photo/", null,
                        "WhatsApp/2.23.20.0 A", "US", "Hit"),
                // must not be misclassified as Facebook just because "facebook.com" is a prefix of the actual host
                makeEntry(Instant.now(), "SFO53-P7", "5.5.5.5", "/blog/", "https://facebook.com.evil.example/page",
                        "Mozilla/5.0 (real browser)", "US", "Hit")
        ));

        var result = dashboardService.socialNetworkRequests(from, Instant.now().plusSeconds(5), 10);

        // the crawler UA hit and the click-through referer hit — the look-alike host is not Facebook
        List<SocialNetworkRequest> facebook = result.get("Facebook");
        assertEquals(List.of("/article/", "/shared/"),
                facebook.stream().map(SocialNetworkRequest::uriStem).sorted().toList());
        SocialNetworkRequest crawlerHit = facebook.stream()
                .filter(r -> "/article/".equals(r.uriStem())).findFirst().orElseThrow();
        assertEquals("Facebook", crawlerHit.uaName());
        assertEquals("United States", crawlerHit.country());

        assertEquals(1, result.get("Fediverse").size());
        assertEquals("/toot/", result.get("Fediverse").getFirst().uriStem());

        assertEquals(1, result.get("WhatsApp").size());
        assertEquals("/photo/", result.get("WhatsApp").getFirst().uriStem());

        assertFalse(result.containsKey("Telegram"));
    }

    @Test
    void socialNetworkRequests_keepsOnlyHitAndMissResults() {
        Instant from = Instant.now();
        repository.saveEntries("logs/social-networks-result-type-test.gz", List.of(
                makeEntry(Instant.now(), "SFO53-P7", "1.1.1.1", "/hit/", null,
                        "facebookexternalhit/1.1", "US", "Hit"),
                makeEntry(Instant.now(), "SFO53-P7", "1.1.1.2", "/refresh-hit/", null,
                        "facebookexternalhit/1.1", "US", "RefreshHit"),
                makeEntry(Instant.now(), "SFO53-P7", "1.1.1.3", "/miss/", null,
                        "facebookexternalhit/1.1", "US", "Miss"),
                makeEntry(Instant.now(), "SFO53-P7", "1.1.1.4", "/filtered/", null,
                        "facebookexternalhit/1.1", "US", "FunctionGeneratedResponse"),
                makeEntry(Instant.now(), "SFO53-P7", "1.1.1.5", "/error/", null,
                        "facebookexternalhit/1.1", "US", "Error")
        ));

        var result = dashboardService.socialNetworkRequests(from, Instant.now().plusSeconds(5), 10);

        assertEquals(List.of("/hit/", "/miss/", "/refresh-hit/"),
                result.get("Facebook").stream().map(SocialNetworkRequest::uriStem).sorted().toList());
    }

    @Test
    void socialNetworkResultTypes_countsEveryResultType() {
        Instant from = Instant.now();
        repository.saveEntries("logs/social-networks-result-types-test.gz", List.of(
                makeEntry(Instant.now(), "SFO53-P7", "1.1.1.1", "/a/", null, "facebookexternalhit/1.1", "US", "Hit"),
                makeEntry(Instant.now(), "SFO53-P7", "1.1.1.2", "/b/", null, "facebookexternalhit/1.1", "US", "Miss"),
                makeEntry(Instant.now(), "SFO53-P7", "1.1.1.3", "/c/", null, "facebookexternalhit/1.1", "US", "FunctionGeneratedResponse"),
                makeEntry(Instant.now(), "SFO53-P7", "1.1.1.4", "/d/", null, "facebookexternalhit/1.1", "US", "Error")
        ));

        var result = dashboardService.socialNetworkResultTypes(from, Instant.now().plusSeconds(5));

        var facebook = result.get("Facebook");
        assertEquals(1, facebook.hit());
        assertEquals(1, facebook.miss());
        assertEquals(1, facebook.function());
        assertEquals(1, facebook.error());
        assertEquals(0, result.get("WhatsApp").total());
    }

    @Test
    void socialNetworkRequests_excludesUrisNotEndingInSlash() {
        Instant from = Instant.now();
        repository.saveEntries("logs/social-networks-static-asset-test.gz", List.of(
                makeEntry(Instant.now(), "SFO53-P7", "1.1.1.1", "/hero.webp", null,
                        "facebookexternalhit/1.1", "US", "Hit"),
                makeEntry(Instant.now(), "SFO53-P7", "1.1.1.1", "/article/", null,
                        "facebookexternalhit/1.1", "US", "Hit")
        ));

        var result = dashboardService.socialNetworkRequests(from, Instant.now().plusSeconds(5), 10);

        assertEquals(1, result.get("Facebook").size());
        assertEquals("/article/", result.get("Facebook").getFirst().uriStem());
    }

    @Test
    void socialNetworkRequests_capsRowsPerNetwork() {
        Instant from = Instant.now();
        List<CloudFrontLogEntry> entries = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            entries.add(makeEntry(Instant.now().plusSeconds(i), "SFO53-P7", "1.1.1." + i, "/p" + i + "/", null,
                    "facebookexternalhit/1.1", "US", "Hit"));
        }
        repository.saveEntries("logs/social-networks-cap-test.gz", entries);

        var result = dashboardService.socialNetworkRequests(from, Instant.now().plusSeconds(10), 3);

        assertEquals(3, result.get("Facebook").size());
        assertEquals("/p4/", result.get("Facebook").getFirst().uriStem());
    }

    @Test
    void coverQueries_onlyCountWebpOrJpgUnderAssetsPosts_andSplitByBlogReferer() {
        Instant from = Instant.now();
        String blog = "https://post-tenebras-lire.net/some-post/";
        repository.saveEntries("logs/covers-test.gz", List.of(
                makeEntry(Instant.now(), "SFO53-P7", "1.1.1.1", "/assets/posts/a.webp", blog, "CoverUa/1.0", "US", "Hit"),
                makeEntry(Instant.now(), "SFO53-P7", "1.1.1.2", "/assets/posts_2024/b.webp", blog, "CoverUa/1.0", "US", "Miss"),
                makeEntry(Instant.now(), "SFO53-P7", "1.1.1.3", "/assets/posts/c.webp", "https://example.com/", "CoverUa/2.0", "US", "Hit"),
                makeEntry(Instant.now(), "SFO53-P7", "1.1.1.4", "/assets/posts/d.webp", null, "CoverUa/2.0", "US", "Hit"),
                makeEntry(Instant.now(), "SFO53-P7", "1.1.1.5", "/assets/posts/e.jpg", blog, "CoverUa/1.0", "US", "Hit"),
                makeEntry(Instant.now(), "SFO53-P7", "1.1.1.7", "/assets/posts/g.png", blog, "CoverUa/1.0", "US", "Hit"),   // not webp/jpg
                makeEntry(Instant.now(), "SFO53-P7", "1.1.1.6", "/img/f.webp", blog, "CoverUa/1.0", "US", "Hit")           // not under /assets/posts
        ));
        Instant to = Instant.now().plusSeconds(5);

        var split = dashboardService.coverRefererSplit(from, to).stream()
                .collect(Collectors.toMap(NameCount::name, NameCount::count));
        assertEquals(3L, split.get("From the blog"));
        assertEquals(2L, split.get("Other"));

        var table = dashboardService.coverUserAgentTable(from, to, 10).stream()
                .collect(Collectors.toMap(CoverUserAgent::name, c -> c));
        assertEquals(5, table.values().stream().mapToLong(CoverUserAgent::total).sum());

        var uas = dashboardService.coverUserAgents(from, to, 10);
        assertEquals(5, uas.stream().mapToLong(NameResultTypeCount::total).sum());

        assertEquals(5, dashboardService.coverRequestsPerDay(from, to).stream()
                .mapToLong(d -> d.hit() + d.miss() + d.function() + d.error()).sum());
    }

    @Test
    void feedReaderQueries_keepFeedRequestsOfFeedReaderGroupOnly() {
        Instant from = Instant.now();
        repository.saveEntries("logs/feed-readers-test.gz", List.of(
                makeEntry(Instant.now(), "SFO53-P7", "2.2.2.1", "/feed.xml", null, "Miniflux/2.0", "US", "Hit"),
                makeEntry(Instant.now(), "SFO53-P7", "2.2.2.1", "/rss.xml", null, "Miniflux/2.0", "US", "Miss"),
                // a reader also fetching the home page still counts, for its feed requests only
                makeEntry(Instant.now(), "SFO53-P7", "2.2.2.1", "/", null, "Miniflux/2.0", "US", "Hit"),
                makeEntry(Instant.now(), "SFO53-P7", "2.2.2.2", "/feed.xml", null, "facebookexternalhit/1.1", "US", "Hit"),
                makeEntry(Instant.now(), "SFO53-P7", "2.2.2.2", "/some-post/", null, "facebookexternalhit/1.1", "US", "Hit")
        ));
        Instant to = Instant.now().plusSeconds(5);

        var uas = dashboardService.feedReaderUserAgents(from, to, 10);
        assertEquals(1, uas.size());
        assertEquals("Miniflux", uas.getFirst().name());
        assertEquals(2, uas.getFirst().total());

    }

    @Test
    void feedSubscribersPerDay_usesAnnouncedCountElseOnePerUserAgentAndSourcePerDay() {
        Instant from = Instant.now();
        repository.saveEntries("logs/feed-subscribers-test.gz", List.of(
                // announced count: highest of the day wins, repeated requests never accumulate
                makeEntry(Instant.now(), "SFO53-P7", "2.2.2.1", "/feed.xml", null, "Feedly/1.0 (poller; 6 subscribers; )", "US", "Hit"),
                makeEntry(Instant.now(), "SFO53-P7", "2.2.2.1", "/feed.xml", null, "Feedly/1.0 (poller; 7 subscribers; )", "US", "Hit"),
                makeEntry(Instant.now(), "SFO53-P7", "2.2.2.1", "/rss.xml", null, "Feedly/1.0 (poller; 7 subscribers; )", "US", "Hit"),
                // no count announced: one per distinct (user agent, source) pair per day, the source being the ASN when hosting, else the IP; repeated requests never accumulate
                makeEntry(Instant.now(), "SFO53-P7", "2.2.2.2", "/feed.xml", null, "Miniflux/2.0", "US", "Hit"),
                makeEntry(Instant.now(), "SFO53-P7", "2.2.2.2", "/rss.xml", null, "Miniflux/2.0", "US", "Hit"),
                makeEntry(Instant.now(), "SFO53-P7", "2.2.2.3", "/feed.xml", null, "Miniflux/2.0", "US", "Hit"),
                // not a feed URI / not a feed reader: ignored
                makeEntry(Instant.now(), "SFO53-P7", "2.2.2.4", "/some-post/", null, "Feedbin feed-id:1 - 1 subscribers", "US", "Hit"),
                makeEntry(Instant.now(), "SFO53-P7", "2.2.2.5", "/feed.xml", null, "facebookexternalhit/1.1", "US", "Hit")
        ));

        var result = dashboardService.feedSubscribersPerDay(from, Instant.now().plusSeconds(5));

        assertEquals(2, result.size());
        assertEquals(2, result.stream().filter(r -> r.name().equals("Miniflux")).findFirst().orElseThrow().count());
        assertEquals(7, result.stream().filter(r -> r.name().equals("Feedly")).findFirst().orElseThrow().count());
    }

    @Test
    void feedSubscribersPerDay_countsHostingAsnOnceAndIspClientsPerIp() {
        Instant from = Instant.now();
        asnInfoRepository.replaceAll(List.of(
                new AsnInfo("24940", "HETZNER-AS", "Hetzner Online GmbH", "DE", "hosting"),
                new AsnInfo("9121", "TTNET", "TTNET A.S.", "TR", "isp")));
        String ua = "Feeder/1.0 (feeder.co/fetcher)";
        repository.saveEntries("logs/feed-subscribers-asn-test.gz", List.of(
                feedEntry("5.5.5.1", ua, "24940"), feedEntry("5.5.5.2", ua, "24940"), feedEntry("5.5.5.3", ua, "24940"),
                feedEntry("6.6.6.1", ua, "9121"), feedEntry("6.6.6.2", ua, "9121"),
                // no ASN (rows ingested before the field existed): falls back to the IP
                feedEntry("7.7.7.1", ua, null), feedEntry("7.7.7.2", ua, null)
        ));

        var result = dashboardService.feedSubscribersPerDay(from, Instant.now().plusSeconds(5));

        assertEquals(1, result.size());
        assertEquals(5, result.getFirst().count()); // 1 hosting ASN + 2 ISP IPs + 2 IPs without ASN
    }

    private CloudFrontLogEntry feedEntry(String ip, String ua, String asn) {
        return new CloudFrontLogEntry(
                Instant.now(), "SFO53-P7", ip, "GET",
                "/feed.xml", 304,
                null, ua,
                "Hit", "Hit", "Hit",
                null, "US", asn
        );
    }

    @Test
    void announcedSubscribers_parsesKnownPatterns() {
        assertEquals(7, DashboardService.announcedSubscribers("Feedly/1.0 (poller; 7 subscribers; )"));
        assertEquals(1, DashboardService.announcedSubscribers("Feedbin feed-id:2878303 - 1 subscribers"));
        assertEquals(1, DashboardService.announcedSubscribers("NewsBlur Feed Fetcher - 1 subscriber - https://www.newsblur.com"));
        assertEquals(0, DashboardService.announcedSubscribers("Reeder/5060003 CFNetwork/3896.200.61"));
        assertEquals(0, DashboardService.announcedSubscribers(null));
    }
}
