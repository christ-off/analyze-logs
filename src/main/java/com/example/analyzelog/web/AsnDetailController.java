package com.example.analyzelog.web;

import com.example.analyzelog.config.AppProperties;
import com.example.analyzelog.model.DailyResultTypeCount;
import com.example.analyzelog.model.NameResultTypeCount;
import com.example.analyzelog.model.SecurityScanReport;
import com.example.analyzelog.service.DashboardService;
import com.example.analyzelog.service.SecurityScanReportService;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.util.List;

@RestController
@RequestMapping("/api/asn-detail")
class AsnDetailController extends DetailControllerBase {

    private final SecurityScanReportService reportService;

    public AsnDetailController(DashboardService dashboardService, AppProperties appProperties,
                               SecurityScanReportService reportService) {
        super(dashboardService, appProperties);
        this.reportService = reportService;
    }

    @GetMapping("/ua-split")
    public List<NameResultTypeCount> uaSplit(
            @RequestParam String asn,
            @RequestParam String from, @RequestParam String to) {
        var range = range(from, to);
        return dashboardService.asnTopUserAgentsByResultType(asn, range.from(), range.to(), appProperties.topLimit());
    }

    @GetMapping("/url-split")
    public List<NameResultTypeCount> urlSplit(
            @RequestParam String asn,
            @RequestParam String from, @RequestParam String to) {
        var range = range(from, to);
        return dashboardService.asnUrlsByResultType(asn, range.from(), range.to(), appProperties.topUrlsLimit());
    }

    @GetMapping("/requests-per-day")
    public List<DailyResultTypeCount> requestsPerDay(
            @RequestParam String asn,
            @RequestParam String from, @RequestParam String to) {
        var range = range(from, to);
        return dashboardService.asnRequestsPerDay(asn, range.from(), range.to());
    }

    // Markdown abuse report of the ASN's security scans (requests the CloudFront function blocked).
    @GetMapping("/report")
    public ResponseEntity<String> report(
            @RequestParam String asn,
            @RequestParam String from, @RequestParam String to) {
        var range = range(from, to);
        // Rebuilt from a number: nothing from the request text reaches the report (400 if not numeric).
        String safeAsn = Long.toString(Long.parseLong(asn));
        SecurityScanReport report = reportService.asnReport(safeAsn, range.from(), range.to());
        if (report.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        String filename = "abuse-AS" + safeAsn + "-" + from + ".md";
        return ResponseEntity.ok()
                .contentType(new MediaType("text", "markdown", StandardCharsets.UTF_8))
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(filename).build().toString())
                .body(report.toMarkdown());
    }
}
