package com.example.analyzelog.model;

import java.util.List;
import java.util.Map;

// Security-scan requests of one ASN, ready to paste into an abuse report.
// linesBySection keeps the configured section order and only holds non-empty sections;
// each line is already formatted ("2026-12-16 23:58:39Z  GET /.env").
public record SecurityScanReport(String asn, List<String> ips, String firstTimestamp, String lastTimestamp,
                                 Map<String, List<String>> linesBySection) {

    public boolean isEmpty() {
        return linesBySection.isEmpty();
    }

    public String toMarkdown() {
        StringBuilder sb = new StringBuilder("# Requests from ")
                .append(String.join(", ", ips)).append(" (AS").append(asn).append(")\n\n")
                .append("From ").append(firstTimestamp).append(" to ").append(lastTimestamp).append(" (UTC)\n");
        linesBySection.forEach((section, lines) -> {
            sb.append("\n## ").append(section).append("\n```\n");
            lines.forEach(line -> sb.append(line).append('\n'));
            sb.append("```\n");
        });
        return sb.toString();
    }
}
