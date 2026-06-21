package com.typeahead.write;

import com.typeahead.cache.CacheRouter;
import com.typeahead.metrics.Metrics;
import com.typeahead.repo.QueryRepository;
import com.typeahead.score.ScoreConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.Collection;
import java.util.Map;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;

class BatchWriterTest {

    WriteBuffer buffer;
    QueryRepository repo;
    CacheRouter cache;
    Metrics metrics;
    ScoreConfig score;
    BatchWriter writer;

    @BeforeEach
    void setUp() {
        buffer = new WriteBuffer();
        repo = mock(QueryRepository.class);
        cache = mock(CacheRouter.class);
        metrics = new Metrics();
        score = new ScoreConfig();
        score.setMaxPrefixLen(12);
        writer = new BatchWriter(buffer, repo, cache, metrics, score);
    }

    @Test
    void emptyBufferDoesNothing() {
        writer.flush();
        verifyNoInteractions(repo, cache);
        assertEquals(0L, metrics.snapshot().get("dbBatches"));
    }

    @Test
    void flushUpsertsAggregatedDeltasAndInvalidatesPrefixes() {
        buffer.add("iphone");
        buffer.add("iphone");
        buffer.add("java");

        writer.flush();

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Long>> deltas = ArgumentCaptor.forClass(Map.class);
        verify(repo).batchUpsert(deltas.capture(), eq(score.getHalfLifeSeconds()), any(Instant.class));
        assertEquals(2L, deltas.getValue().get("iphone"));
        assertEquals(1L, deltas.getValue().get("java"));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Collection<String>> prefixes = ArgumentCaptor.forClass(Collection.class);
        verify(cache).invalidate(prefixes.capture());
        assertTrue(prefixes.getValue().contains("i"));
        assertTrue(prefixes.getValue().contains("iphone"));
        assertTrue(prefixes.getValue().contains("java"));

        assertEquals(1L, metrics.snapshot().get("dbBatches"));
        assertEquals(2L, metrics.snapshot().get("rowsWritten")); // 2 distinct queries
        assertEquals(0, buffer.size());
    }
}
