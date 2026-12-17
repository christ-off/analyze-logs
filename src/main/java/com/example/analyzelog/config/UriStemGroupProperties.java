package com.example.analyzelog.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

// "security-sections" is the only place scan patterns are written: each section is a report
// category (ASN page, abuse report), and "groups" gets a synthetic "Security scans" group in
// front, made of all the sections' patterns, so the main dashboard stays one synthetic bucket.
// Sections are matched in the order given: the first matching section wins.
@ConfigurationProperties(prefix = "uri-stem-groups")
public record UriStemGroupProperties(List<Group> groups, List<String> securityExcludes,
                                     List<Group> securitySections) {
    public static final String SECURITY_SCANS = "Security scans";

    public UriStemGroupProperties {
        securityExcludes = securityExcludes == null ? List.of() : securityExcludes;
        List<String> shared = securityExcludes;
        securitySections = securitySections == null ? List.<Group>of() : securitySections.stream()
                .map(s -> new Group(s.name(), s.patterns(), true, shared, null))
                .toList();
        List<Group> all = new ArrayList<>();
        if (!securitySections.isEmpty()) {
            all.add(new Group(SECURITY_SCANS,
                    securitySections.stream().flatMap(s -> s.patterns().stream()).toList(),
                    true, shared, null));
        }
        if (groups != null) {
            all.addAll(groups);
        }
        groups = List.copyOf(all);
    }

    public record Group(String name, List<String> patterns, @DefaultValue("false") boolean security,
                        List<String> excludes, List<String> extensions) {
        // "extensions" is shorthand: each "ext" adds the pattern "%.ext" to the group's patterns.
        public Group {
            excludes = excludes == null ? List.of() : excludes;
            patterns = Stream.concat(
                    patterns == null ? Stream.<String>empty() : patterns.stream(),
                    extensions == null ? Stream.<String>empty() : extensions.stream().map(e -> "%." + e)).toList();
        }
    }
}
