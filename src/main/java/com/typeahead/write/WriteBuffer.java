package com.typeahead.write;

import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;

/**
 * Thread-safe in-memory aggregation of search submissions between flushes.
 * Repeated queries are summed here so the batch writer issues one upsert per
 * distinct query rather than one DB write per request.
 */
@Component
public class WriteBuffer {

    private final ConcurrentHashMap<String, LongAdder> counts = new ConcurrentHashMap<>();

    /** Record one search for the (already normalized) query. */
    public void add(String query) {
        counts.computeIfAbsent(query, k -> new LongAdder()).increment();
    }

    /** Number of distinct queries currently buffered. */
    public int size() {
        return counts.size();
    }

    /**
     * Atomically (per-key) take the current aggregated counts and reset the
     * buffer. Uses remove() per key so increments arriving during the drain are
     * not silently dropped — they simply land in the next batch.
     */
    public Map<String, Long> drainAndReset() {
        Map<String, Long> out = new HashMap<>();
        for (String key : new LinkedHashSet<>(counts.keySet())) {
            LongAdder adder = counts.remove(key);
            if (adder != null) {
                long v = adder.sum();
                if (v > 0) out.put(key, v);
            }
        }
        return out;
    }

    /**
     * All cache prefixes affected by a query, length 1..min(len, maxLen),
     * lowercased. These are the suggestion-cache keys that must be invalidated
     * when this query's counts change.
     */
    public static Set<String> prefixesOf(String query, int maxLen) {
        Set<String> prefixes = new LinkedHashSet<>();
        String q = query.toLowerCase();
        int limit = Math.min(q.length(), maxLen);
        for (int i = 1; i <= limit; i++) {
            prefixes.add(q.substring(0, i));
        }
        return prefixes;
    }
}
