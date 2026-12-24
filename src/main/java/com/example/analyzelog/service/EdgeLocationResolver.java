package com.example.analyzelog.service;

import org.springframework.stereotype.Component;

import java.util.regex.Pattern;

@Component
public class EdgeLocationResolver {

    private static final Pattern IATA = Pattern.compile("^([A-Z]{3})\\d+(?:-P\\d+)?$");

    public String extractIata(String raw) {
        if (raw == null || raw.isBlank()) return null;
        var m = IATA.matcher(raw);
        return m.matches() ? m.group(1) : null;
    }
}
