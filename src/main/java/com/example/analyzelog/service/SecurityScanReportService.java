package com.example.analyzelog.service;

import com.example.analyzelog.model.SecurityScanReport;
import com.example.analyzelog.util.TimestampFormat;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

// Builds the ASN abuse report: the security-pattern requests the CloudFront function blocked,
// grouped by report section (the SQL and section list come from DashboardService's configuration).
@Service
public class SecurityScanReportService {

    private final JdbcTemplate jdbc;
    private final DashboardService dashboardService;

    public SecurityScanReportService(JdbcTemplate jdbc, DashboardService dashboardService) {
        this.jdbc = jdbc;
        this.dashboardService = dashboardService;
    }

    public SecurityScanReport asnReport(String asn, Instant from, Instant to) {
        Map<String, List<String>> bySection = new LinkedHashMap<>();
        dashboardService.securitySectionNames().forEach(name -> bySection.put(name, new ArrayList<>()));
        List<String> ips = new ArrayList<>();
        String[] range = new String[2];
        jdbc.query(dashboardService.asnSecurityScanSql(), (RowCallbackHandler) rs -> {
            String ts = formatTimestamp(rs.getString("timestamp"));
            range[0] = range[0] == null ? ts : range[0];
            range[1] = ts;
            String ip = rs.getString("client_ip");
            if (!ips.contains(ip)) {
                ips.add(ip);
            }
            bySection.computeIfAbsent(rs.getString("name"), _ -> new ArrayList<>())
                    .add(ts + "  " + rs.getString("method") + " " + rs.getString("uri_stem"));
        }, TimestampFormat.sqlValue(from), TimestampFormat.sqlValue(to), asn);
        bySection.values().removeIf(List::isEmpty);
        Collections.sort(ips);
        return new SecurityScanReport(asn, ips, range[0], range[1], bySection);
    }

    // Stored as 2026-12-16T23:58:39.000Z → 2026-12-16 23:58:39Z
    private static String formatTimestamp(String stored) {
        return stored.substring(0, 19).replace('T', ' ') + "Z";
    }
}
