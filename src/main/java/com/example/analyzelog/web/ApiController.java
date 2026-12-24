package com.example.analyzelog.web;

import com.example.analyzelog.config.AppProperties;
import com.example.analyzelog.model.AsnResultTypeCount;
import com.example.analyzelog.model.BlockedUserAgent;
import com.example.analyzelog.model.CountryResultTypeCount;
import com.example.analyzelog.model.DailyResultTypeCount;
import com.example.analyzelog.model.CountryStats;
import com.example.analyzelog.model.DateRange;
import com.example.analyzelog.model.DisobedientBot;
import com.example.analyzelog.model.NameCount;
import com.example.analyzelog.model.NameResultTypeCount;
import com.example.analyzelog.model.ObedientBot;
import com.example.analyzelog.model.RobotsTxtSkippingBot;
import com.example.analyzelog.model.SiteConfigFetcher;
import com.example.analyzelog.model.SocialNetworkRequest;
import com.example.analyzelog.model.UnknownUaRequest;
import com.example.analyzelog.service.DashboardService;
import com.example.analyzelog.service.RobotsService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api")
class ApiController {

    private static final Logger log = LoggerFactory.getLogger(ApiController.class);
    private static final int MAIN_PAGE_TOP_LIMIT = 20;

    private final DashboardService dashboardService;
    private final AppProperties appProperties;
    private final RobotsService robotsService;

    public ApiController(DashboardService dashboardService, AppProperties appProperties,
                         RobotsService robotsService) {
        this.dashboardService = dashboardService;
        this.appProperties = appProperties;
        this.robotsService = robotsService;
    }

    @GetMapping("/ua-groups")
    public List<NameCount> uaGroups(DateRange range) {
        return dashboardService.uaGroupCounts(range.from(), range.to());
    }

    @GetMapping("/ua-names-split")
    public List<NameResultTypeCount> uaNames(DateRange range) {
        return dashboardService.topUserAgentsByResultType(range.from(), range.to(), MAIN_PAGE_TOP_LIMIT);
    }

    @GetMapping("/asns")
    public List<AsnResultTypeCount> asns(DateRange range) {
        return dashboardService.topAsnsByResultType(range.from(), range.to());
    }

    @GetMapping("/countries")
    public List<CountryResultTypeCount> countries(DateRange range) {
        return dashboardService.topCountriesByResultType(range.from(), range.to(), MAIN_PAGE_TOP_LIMIT);
    }

    @GetMapping("/country-stats")
    public List<CountryStats> countryStats(DateRange range) {
        return dashboardService.countryStats(range.from(), range.to());
    }

    @GetMapping("/top-urls-split")
    public List<NameResultTypeCount> topUrlsSplit(DateRange range) {
        return dashboardService.topUrlsByResultType(range.from(), range.to(), appProperties.topUrlsLimit());
    }

    @GetMapping("/requests-per-day")
    public List<DailyResultTypeCount> requestsPerDay(DateRange range) {
        return dashboardService.requestsPerDay(range.from(), range.to());
    }

    @GetMapping("/human-ua-names-split")
    public List<NameResultTypeCount> humanUaNames(DateRange range) {
        return dashboardService.humanTopUserAgentsByResultType(range.from(), range.to(), MAIN_PAGE_TOP_LIMIT);
    }

    @GetMapping("/human-countries")
    public List<CountryResultTypeCount> humanCountries(DateRange range) {
        return dashboardService.humanTopCountriesByResultType(range.from(), range.to(), MAIN_PAGE_TOP_LIMIT);
    }

    @GetMapping("/human-top-urls-split")
    public List<NameResultTypeCount> humanTopUrls(DateRange range) {
        return dashboardService.humanTopUrlsByResultType(range.from(), range.to(), appProperties.topUrlsLimit());
    }

    @GetMapping("/human-referers")
    public List<NameCount> humanReferers(DateRange range) {
        return dashboardService.humanTopReferers(range.from(), range.to(), appProperties.topReferersLimit());
    }

    @GetMapping("/human-requests-per-day")
    public List<DailyResultTypeCount> humanRequestsPerDay(DateRange range) {
        return dashboardService.humanRequestsPerDay(range.from(), range.to());
    }

    @GetMapping("/human-count")
    public long humanCount(DateRange range) {
        return dashboardService.humanCount(range.from(), range.to());
    }

    @GetMapping("/human-unknown-uas")
    public List<UnknownUaRequest> humanUnknownUas(DateRange range) {
        return dashboardService.unknownUaRequests(range.from(), range.to(), appProperties.topDetailLimit());
    }

    @GetMapping("/platforms")
    public List<NameCount> platforms(DateRange range) {
        return dashboardService.platformCounts(range.from(), range.to());
    }

    @GetMapping("/referers")
    public List<NameCount> referers(DateRange range) {
        return dashboardService.topReferers(range.from(), range.to(), appProperties.topReferersLimit());
    }

    @GetMapping("/top-search-bots")
    public List<NameResultTypeCount> topSearchBots(DateRange range) {
        return dashboardService.topSearchBots(range.from(), range.to(), MAIN_PAGE_TOP_LIMIT);
    }

    @GetMapping("/top-ai-bots")
    public List<NameResultTypeCount> topAiBots(DateRange range) {
        return dashboardService.topAiBots(range.from(), range.to(), MAIN_PAGE_TOP_LIMIT);
    }

    @GetMapping("/top-other-bots")
    public List<NameResultTypeCount> topOtherBots(DateRange range) {
        return dashboardService.topOtherBots(range.from(), range.to(), MAIN_PAGE_TOP_LIMIT);
    }

    @GetMapping("/browser-config")
    public List<SiteConfigFetcher> browserConfig(DateRange range) {
        return dashboardService.browserConfigFetches(range.from(), range.to(), appProperties.topLimit());
    }

    @GetMapping("/blocked-feed-readers")
    public List<BlockedUserAgent> blockedFeedReaders(DateRange range) {
        return dashboardService.blockedFeedReaders(range.from(), range.to(), appProperties.topDetailLimit());
    }

    @GetMapping("/blocked-fediverse")
    public List<BlockedUserAgent> blockedFediverse(DateRange range) {
        return dashboardService.blockedFediverseApps(range.from(), range.to(), appProperties.topDetailLimit());
    }

    @GetMapping("/robots-disobedient")
    public List<DisobedientBot> robotsDisobedient(DateRange range) {
        return robotsService.findDisobedientBots(range.from(), range.to());
    }

    @GetMapping("/robots-obedient")
    public List<ObedientBot> robotsObedient(DateRange range) {
        return robotsService.findObedientBots(range.from(), range.to());
    }

    @GetMapping("/robots-skipped")
    public List<RobotsTxtSkippingBot> robotsSkipped(DateRange range) {
        return robotsService.findBotsSkippingRobotsTxt(range.from(), range.to());
    }

    @GetMapping("/social-networks")
    public Map<String, List<SocialNetworkRequest>> socialNetworks(DateRange range) {
        return dashboardService.socialNetworkRequests(range.from(), range.to(), appProperties.topUrlsLimit());
    }

    @GetMapping("/social-networks/result-types")
    public Map<String, NameResultTypeCount> socialNetworkResultTypes(DateRange range) {
        return dashboardService.socialNetworkResultTypes(range.from(), range.to());
    }

    @GetMapping("/robots-refresh")
    public String robotsRefresh() {
        try {
            robotsService.refresh();
            return "OK — refreshed at " + robotsService.getRefreshedAt().orElse("?");
        } catch (Exception e) {
            log.error("Failed to refresh robots data", e);
            return "Error: robots refresh failed, see server logs for details";
        }
    }
}
