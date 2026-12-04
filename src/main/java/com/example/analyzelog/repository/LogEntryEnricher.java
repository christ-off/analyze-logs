package com.example.analyzelog.repository;

/**
 * Derives the enriched columns persisted with each log entry. Implemented in the service layer
 * so that the repository does not depend on services.
 */
public interface LogEntryEnricher {

    String uaName(String userAgent);

    String edgeLocationIata(String edgeLocation);
}