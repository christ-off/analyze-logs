package com.example.analyzelog.web;

import com.example.analyzelog.config.AppProperties;
import com.example.analyzelog.model.DailyResultTypeCount;
import com.example.analyzelog.model.NameResultTypeCount;
import com.example.analyzelog.model.SecurityScanReport;
import com.example.analyzelog.service.DashboardService;
import com.example.analyzelog.service.SecurityScanReportService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

import java.time.Instant;
import java.time.LocalDate;
import java.time.Month;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@WebMvcTest(AsnDetailController.class)
@EnableConfigurationProperties(AppProperties.class)
class AsnDetailControllerTest {

    @Autowired
    MockMvcTester mvc;

    @MockitoBean
    DashboardService dashboardService;

    @MockitoBean
    SecurityScanReportService reportService;

    @Test
    void uaSplitReturnsJson() {
        when(dashboardService.asnTopUserAgentsByResultType(eq("24940"), any(Instant.class), any(Instant.class), anyInt()))
                .thenReturn(List.of(new NameResultTypeCount("Miniflux", 50, 10, 0, 2)));

        assertThat(mvc.get().uri("/api/asn-detail/ua-split")
                .param("asn", "24940")
                .param("from", "2026-01-01").param("to", "2026-01-31")
                .exchange())
                .hasStatusOk()
                .hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON)
                .bodyJson()
                .extractingPath("$[0].name").isEqualTo("Miniflux");

        assertThat(mvc.get().uri("/api/asn-detail/ua-split")
                .param("asn", "24940")
                .param("from", "2026-01-01").param("to", "2026-01-31")
                .exchange())
                .hasStatusOk()
                .bodyJson()
                .extractingPath("$[0].hit").isEqualTo(50);
    }

    @Test
    void urlSplitReturnsJson() {
        when(dashboardService.asnUrlsByResultType(eq("24940"), any(Instant.class), any(Instant.class), anyInt()))
                .thenReturn(List.of(new NameResultTypeCount("/feed.xml", 40, 10, 0, 2)));

        assertThat(mvc.get().uri("/api/asn-detail/url-split")
                .param("asn", "24940")
                .param("from", "2026-01-01").param("to", "2026-01-31")
                .exchange())
                .hasStatusOk()
                .hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON)
                .bodyJson()
                .extractingPath("$[0].name").isEqualTo("/feed.xml");

        assertThat(mvc.get().uri("/api/asn-detail/url-split")
                .param("asn", "24940")
                .param("from", "2026-01-01").param("to", "2026-01-31")
                .exchange())
                .hasStatusOk()
                .bodyJson()
                .extractingPath("$[0].hit").isEqualTo(40);
    }

    @Test
    void requestsPerDayReturnsJson() {
        when(dashboardService.asnRequestsPerDay(eq("24940"), any(Instant.class), any(Instant.class)))
                .thenReturn(List.of(new DailyResultTypeCount(LocalDate.of(2026, Month.JANUARY, 15), 10, 2, 0, 0)));

        assertThat(mvc.get().uri("/api/asn-detail/requests-per-day")
                .param("asn", "24940")
                .param("from", "2026-01-01").param("to", "2026-01-31")
                .exchange())
                .hasStatusOk()
                .bodyJson()
                .extractingPath("$[0].hit").isEqualTo(10);
    }

    @Test
    void reportDownloadsMarkdown() {
        var report = new SecurityScanReport("396982", List.of("1.2.3.4"),
                "2026-12-16 23:58:39Z", "2026-12-16 23:58:40Z",
                Map.of("Environment files", List.of("2026-12-16 23:58:39Z  GET /.env")));
        when(reportService.asnReport(eq("396982"), any(Instant.class), any(Instant.class)))
                .thenReturn(report);

        var result = mvc.get().uri("/api/asn-detail/report")
                .param("asn", "396982").param("from", "2026-12-16").param("to", "2026-12-17").exchange();

        assertThat(result).hasStatusOk()
                .hasHeader("Content-Disposition", "attachment; filename=\"abuse-AS396982-2026-12-16.md\"")
                .bodyText().startsWith("# Requests from 1.2.3.4 (AS396982)").contains("## Environment files");
    }

    @Test
    void reportIs404WhenNoScans() {
        when(reportService.asnReport(eq("24940"), any(Instant.class), any(Instant.class)))
                .thenReturn(new SecurityScanReport("24940", List.of(), null, null, Map.of()));

        assertThat(mvc.get().uri("/api/asn-detail/report")
                .param("asn", "24940").param("from", "2026-12-16").param("to", "2026-12-17").exchange())
                .hasStatus(404);
    }

    @Test
    void reportIs400WhenAsnIsNotNumeric() {
        assertThat(mvc.get().uri("/api/asn-detail/report")
                .param("asn", "<script>alert(1)</script>")
                .param("from", "2026-12-16").param("to", "2026-12-17").exchange())
                .hasStatus(400);

        verifyNoInteractions(reportService);
    }
}
