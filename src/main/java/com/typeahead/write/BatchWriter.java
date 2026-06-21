package com.typeahead.write;

import com.typeahead.cache.CacheRouter;
import com.typeahead.metrics.Metrics;
import com.typeahead.repo.QueryRepository;
import com.typeahead.score.ScoreConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * Drains the {@link WriteBuffer} into Postgres in one batched upsert and
 * invalidates the suggestion-cache prefixes whose rankings may have changed.
 * Flushes on a timer; {@link com.typeahead.service.SearchService} also calls
 * {@link #flush()} when the buffer reaches the configured size.
 */
@Component
public class BatchWriter {

    private static final Logger log = LoggerFactory.getLogger(BatchWriter.class);

    private final WriteBuffer buffer;
    private final QueryRepository repo;
    private final CacheRouter cache;
    private final Metrics metrics;
    private final ScoreConfig score;

    public BatchWriter(WriteBuffer buffer, QueryRepository repo, CacheRouter cache,
                       Metrics metrics, ScoreConfig score) {
        this.buffer = buffer;
        this.repo = repo;
        this.cache = cache;
        this.metrics = metrics;
        this.score = score;
    }

    @Scheduled(fixedDelayString = "${batch.interval-ms}")
    public synchronized void flush() {
        Map<String, Long> deltas = buffer.drainAndReset();
        if (deltas.isEmpty()) {
            return;
        }

        repo.batchUpsert(deltas, score.getHalfLifeSeconds(), Instant.now());
        metrics.recordBatch(deltas.size());

        Set<String> affected = new LinkedHashSet<>();
        for (String query : deltas.keySet()) {
            affected.addAll(WriteBuffer.prefixesOf(query, score.getMaxPrefixLen()));
        }
        cache.invalidate(affected);

        long total = deltas.values().stream().mapToLong(Long::longValue).sum();
        log.info("Flushed batch: {} distinct queries ({} searches), invalidated {} prefixes",
                deltas.size(), total, affected.size());
    }
}
