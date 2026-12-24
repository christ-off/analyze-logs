package com.example.analyzelog.service;

import com.example.analyzelog.repository.LogEntryEnricher;
import org.springframework.stereotype.Component;

@Component
public class DefaultLogEntryEnricher implements LogEntryEnricher {

    private final ReloadableClassifierService classifier;

    public DefaultLogEntryEnricher(ReloadableClassifierService classifier) {
        this.classifier = classifier;
    }

    @Override
    public String uaName(String userAgent) {
        return classifier.classify(userAgent);
    }
}
