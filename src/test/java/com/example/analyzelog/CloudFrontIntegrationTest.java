package com.example.analyzelog;

import com.example.analyzelog.model.CloudFrontLogEntry;
import com.example.analyzelog.parser.CloudFrontLogParser;
import com.example.analyzelog.repository.LogRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.zip.GZIPInputStream;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class CloudFrontIntegrationTest {

    private static final String LOG_FILE = "/E1Z5N5X273TPT1.2026-04-04-12.27178cb4.gz";

    @TempDir
    static Path tempDir;

    @DynamicPropertySource
    static void overrideDataSource(DynamicPropertyRegistry registry) {
        String dbUrl = "jdbc:sqlite:" + tempDir.resolve("integration-test.db");
        registry.add("spring.datasource.url", () -> dbUrl);
        registry.add("app.db-path", () -> tempDir.resolve("integration-test.db").toString());
    }

    @Autowired
    CloudFrontLogParser parser;

    @Autowired
    LogRepository repository;

    @Autowired
    JdbcTemplate jdbc;

    private String decompress(String resource) throws IOException {
        try (InputStream raw = getClass().getResourceAsStream(resource);
             GZIPInputStream gzip = new GZIPInputStream(raw)) {
            return new String(gzip.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void parsesAllEntries() throws IOException {
        List<CloudFrontLogEntry> entries = parser.parse(decompress(LOG_FILE));

        assertEquals(3, entries.size());
    }

    @Test
    void persistsToDatabase() throws IOException {
        List<CloudFrontLogEntry> entries = parser.parse(decompress(LOG_FILE));
        String s3Key = "AWSLogs/424590257573/CloudFront/E1Z5N5X273TPT1.2026-04-04-12.27178cb4.gz";

        repository.saveEntries(s3Key, entries);

        assertEquals(3, jdbc.queryForObject("SELECT COUNT(*) FROM cloudfront_logs", Integer.class));
        assertTrue(repository.isAlreadyFetched(s3Key));
    }
}