package com.example.analyzelog.web;

import com.example.analyzelog.model.DailyNameCount;
import com.example.analyzelog.model.NameCount;
import com.example.analyzelog.service.DashboardService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import java.time.Instant;
import java.time.LocalDate;
import java.time.Month;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@WebMvcTest({BrowsersController.class, BrowsersApiController.class})
class BrowsersControllerTest {

    @Autowired
    MockMvcTester mvc;

    @MockitoBean
    DashboardService dashboardService;

    @Test
    void pageRendersBrowsersViewWithDefaultRange() {
        assertThat(mvc.get().uri("/browsers").exchange())
                .hasStatusOk()
                .hasViewName("browsers")
                .model().containsEntry("activeRange", "7d");
    }

    @Test
    void pageKeepsCustomRange() {
        assertThat(mvc.get().uri("/browsers").param("from", "2026-01-01").param("to", "2026-01-31").exchange())
                .model().containsEntry("activeRange", "custom");
    }

    @Test
    void sharesReturnsJson() {
        when(dashboardService.browserShares(any(Instant.class), any(Instant.class)))
                .thenReturn(List.of(new NameCount("Chrome", 80), new NameCount("Firefox", 20)));

        assertThat(get("/api/browsers/shares"))
                .hasStatusOk()
                .hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON)
                .bodyJson()
                .extractingPath("$[0].name").isEqualTo("Chrome");
    }

    @Test
    void requestsPerDayReturnsJson() {
        when(dashboardService.browserRequestsPerDay(any(Instant.class), any(Instant.class)))
                .thenReturn(List.of(new DailyNameCount(LocalDate.of(2026, Month.JANUARY, 15), "Edge", 7)));

        assertThat(get("/api/browsers/requests-per-day"))
                .hasStatusOk()
                .bodyJson()
                .extractingPath("$[0].count").isEqualTo(7);
    }

    @Test
    void invalidDateRangeReturns400() {
        assertThat(mvc.get().uri("/api/browsers/shares")
                .param("from", "2026-02-01").param("to", "2026-01-01")
                .exchange())
                .hasStatus(HttpStatus.BAD_REQUEST);
    }

    private MvcTestResult get(String uri) {
        return mvc.get().uri(uri)
                .param("from", "2026-01-01").param("to", "2026-01-31")
                .exchange();
    }
}