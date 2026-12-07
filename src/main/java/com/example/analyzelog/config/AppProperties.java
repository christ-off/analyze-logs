package com.example.analyzelog.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app")
public record AppProperties(
        Aws aws,
        String dbPath,
        int topLimit,
        int topDetailLimit,
        int topUrlsLimit,
        int topReferersLimit,
        int nbMonthsToKeep,
        String robotsUrl) {

    public record Aws(String region, String bucket, String prefix) {}
}