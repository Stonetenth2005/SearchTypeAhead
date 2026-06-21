package com.typeahead.metrics;

import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/** Lightweight in-process counters for the performance report. */
@Component
public class Metrics {
    private final AtomicLong cacheHits = new AtomicLong();
    private final AtomicLong cacheMisses = new AtomicLong();
    private final AtomicLong dbReads = new AtomicLong();
    private final AtomicLong rowsWritten = new AtomicLong();
    private final AtomicLong dbBatches = new AtomicLong();
    private final AtomicLong searchRequests = new AtomicLong();

    public void cacheHit() { cacheHits.incrementAndGet(); }
    public void cacheMiss() { cacheMisses.incrementAndGet(); }
    public void dbRead() { dbReads.incrementAndGet(); }
    public void recordBatch(long rows) { dbBatches.incrementAndGet(); rowsWritten.addAndGet(rows); }
    public void searchRequest() { searchRequests.incrementAndGet(); }

    public double hitRate() {
        long h = cacheHits.get(), m = cacheMisses.get();
        long total = h + m;
        return total == 0 ? 0.0 : (double) h / total;
    }

    /** searchRequests / dbBatches — how many search requests each DB write absorbs. */
    public double writeReductionRatio() {
        long b = dbBatches.get();
        return b == 0 ? 0.0 : (double) searchRequests.get() / b;
    }

    public Map<String, Object> snapshot() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("cacheHits", cacheHits.get());
        m.put("cacheMisses", cacheMisses.get());
        m.put("cacheHitRate", hitRate());
        m.put("dbReads", dbReads.get());
        m.put("dbBatches", dbBatches.get());
        m.put("rowsWritten", rowsWritten.get());
        m.put("searchRequests", searchRequests.get());
        m.put("writeReductionRatio", writeReductionRatio());
        return m;
    }
}
