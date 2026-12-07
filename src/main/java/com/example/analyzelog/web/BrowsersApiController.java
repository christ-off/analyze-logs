package com.example.analyzelog.web;

import com.example.analyzelog.model.DailyNameCount;
import com.example.analyzelog.model.DateRange;
import com.example.analyzelog.model.NameCount;
import com.example.analyzelog.service.DashboardService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/browsers")
class BrowsersApiController {

    private final DashboardService dashboardService;

    public BrowsersApiController(DashboardService dashboardService) {
        this.dashboardService = dashboardService;
    }

    @GetMapping("/requests-per-day")
    public List<DailyNameCount> requestsPerDay(@RequestParam String from, @RequestParam String to) {
        var range = DateRange.fromParams(from, to);
        return dashboardService.browserRequestsPerDay(range.from(), range.to());
    }

    @GetMapping("/device-types")
    public List<NameCount> deviceTypes(@RequestParam String from, @RequestParam String to) {
        var range = DateRange.fromParams(from, to);
        return dashboardService.browserRequestsByDeviceType(range.from(), range.to());
    }
}