package com.example.analyzelog.service;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

class EdgeLocationResolverTest {

    private static EdgeLocationResolver resolver;

    @BeforeAll
    static void setUp() {
        resolver = new EdgeLocationResolver();
    }

    // --- extractIata ---

    @ParameterizedTest
    @CsvSource({
        "CDG55-P2,  CDG",
        "SFO53-P7,  SFO",
        "LHR5-P1,   LHR",
        "ATL59-P10, ATL",
        "ORD56-P13, ORD",
        "HKG54-P1,  HKG",
    })
    void extractIata_validCodes(String raw, String expectedIata) {
        assertEquals(expectedIata.strip(), resolver.extractIata(raw));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"  ", "NOTACODE", "cdg55-P2", "123-P1"})
    void extractIata_invalidOrBlank_returnsNull(String raw) {
        assertNull(resolver.extractIata(raw));
    }
}
