package com.example.analyzelog.config;

import com.example.analyzelog.config.UriStemGroupProperties.Group;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UriStemGroupPropertiesTest {

    private static UriStemGroupProperties props() {
        return new UriStemGroupProperties(
                List.of(new Group("Feeds", List.of("/feed.xml"), false, null, null)),
                List.of("/feed.xml"),
                List.of(new Group("Environment files", List.of("%.env%"), false, null, null),
                        new Group("Cloud credentials", null, false, null, List.of("tfstate"))));
    }

    @Test
    void securityScansGroupIsBuiltFirstFromAllSections() {
        var groups = props().groups();

        assertEquals(List.of("Security scans", "Feeds"), groups.stream().map(Group::name).toList());
        var scans = groups.getFirst();
        assertTrue(scans.security());
        assertEquals(List.of("%.env%", "%.tfstate"), scans.patterns());
        assertEquals(List.of("/feed.xml"), scans.excludes());
    }

    @Test
    void sectionsAreSecurityAndShareTheExcludes() {
        var sections = props().securitySections();

        assertEquals(List.of("Environment files", "Cloud credentials"), sections.stream().map(Group::name).toList());
        assertTrue(sections.stream().allMatch(s -> s.security() && s.excludes().equals(List.of("/feed.xml"))));
    }

    @Test
    void withoutSectionsThereIsNoSecurityGroup() {
        var p = new UriStemGroupProperties(null, null, null);

        assertTrue(p.groups().isEmpty());
        assertTrue(p.securitySections().isEmpty());
    }
}
