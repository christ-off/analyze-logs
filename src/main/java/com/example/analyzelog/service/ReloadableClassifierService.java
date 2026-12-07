package com.example.analyzelog.service;

import jakarta.annotation.PostConstruct;
import org.springframework.context.annotation.DependsOn;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

@Service
@DependsOn("liquibase")
public class ReloadableClassifierService {

    private final JdbcTemplate jdbc;
    private final AtomicReference<UserAgentClassifier> classifier = new AtomicReference<>();

    public ReloadableClassifierService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @PostConstruct
    public void load() {
        // Labels by ua_label, not ua_name: several rules can share one label (all Fediverse
        // clients classify as 'Fediverse'), so cloudfront_logs.ua_name holds a label that may
        // map to multiple static_ua rows. Every other rule has ua_label == ua_name.
        List<UaClassifierRule> rules = jdbc.query(
                "SELECT pattern, ua_label FROM static_ua WHERE pattern IS NOT NULL ORDER BY sort_order",
                (rs, _) -> new UaClassifierRule(rs.getString("pattern"), rs.getString("ua_label")));
        classifier.set(new UserAgentClassifier(rules));
    }

    public String classify(String ua) {
        return classifier.get().classify(ua);
    }

    public void reload() {
        load();
    }
}
