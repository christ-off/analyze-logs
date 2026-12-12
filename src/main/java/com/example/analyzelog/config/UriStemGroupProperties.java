package com.example.analyzelog.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.util.List;
import java.util.stream.Stream;

@ConfigurationProperties(prefix = "uri-stem-groups")
public record UriStemGroupProperties(List<Group> groups) {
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