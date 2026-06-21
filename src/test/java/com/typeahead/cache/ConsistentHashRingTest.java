package com.typeahead.cache;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ConsistentHashRingTest {

    @Test
    void mapsKeyToOneOfTheNodes() {
        var ring = new ConsistentHashRing(List.of("n0", "n1", "n2"), 150);
        String node = ring.getNode("iphone");
        assertTrue(List.of("n0", "n1", "n2").contains(node));
    }

    @Test
    void sameKeyAlwaysSameNode() {
        var ring = new ConsistentHashRing(List.of("n0", "n1", "n2"), 150);
        assertEquals(ring.getNode("iphone"), ring.getNode("iphone"));
    }

    @Test
    void distributesRoughlyEvenly() {
        var ring = new ConsistentHashRing(List.of("n0", "n1", "n2"), 200);
        Map<String, Integer> counts = new HashMap<>();
        for (int i = 0; i < 30000; i++) {
            counts.merge(ring.getNode("k" + i), 1, Integer::sum);
        }
        for (int c : counts.values()) {
            assertTrue(c > 7000 && c < 13000, "skew too high: " + counts);
        }
    }

    @Test
    void removingNodeRemapsMinimalKeys() {
        var full = new ConsistentHashRing(List.of("n0", "n1", "n2"), 200);
        var fewer = new ConsistentHashRing(List.of("n0", "n1"), 200);
        int movedAwayFromSurvivors = 0;
        for (int i = 0; i < 10000; i++) {
            String k = "k" + i;
            String before = full.getNode(k);
            if (!before.equals("n2") && !before.equals(fewer.getNode(k))) {
                movedAwayFromSurvivors++;
            }
        }
        // Keys that lived on surviving nodes should mostly stay put.
        assertTrue(movedAwayFromSurvivors < 1500,
                "too many non-n2 keys remapped: " + movedAwayFromSurvivors);
    }

    @Test
    void emptyNodeListRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> new ConsistentHashRing(List.of(), 100));
    }
}
