package com.example.analyzelog.service;

import com.example.analyzelog.repository.LogEntryEnricher;
import org.springframework.stereotype.Component;

@Component
public class DefaultLogEntryEnricher implements LogEntryEnricher {

    private final ReloadableClassifierService classifier;
    private final EdgeLocationResolver edgeLocationResolver;

    public DefaultLogEntryEnricher(ReloadableClassifierService classifier,
                                   EdgeLocationResolver edgeLocationResolver) {
        this.classifier = classifier;
        this.edgeLocationResolver = edgeLocationResolver;
    }

    @Override
    public String uaName(String userAgent) {
        return classifier.classify(userAgent);
    }

    @Override
    public String edgeLocationIata(String edgeLocation) {
        return edgeLocationResolver.extractIata(edgeLocation);
    }
}