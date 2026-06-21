package com.typeahead.service;

import com.typeahead.config.BatchProperties;
import com.typeahead.metrics.Metrics;
import com.typeahead.write.BatchWriter;
import com.typeahead.write.WriteBuffer;
import org.springframework.stereotype.Service;

import java.util.Map;

/**
 * Handles search submissions. Does NOT write to Postgres synchronously — it
 * buffers an aggregated increment and returns immediately. A size threshold or
 * the scheduled timer triggers the actual batched write.
 */
@Service
public class SearchService {

    private final WriteBuffer buffer;
    private final BatchWriter batchWriter;
    private final Metrics metrics;
    private final BatchProperties batchProps;

    public SearchService(WriteBuffer buffer, BatchWriter batchWriter, Metrics metrics,
                         BatchProperties batchProps) {
        this.buffer = buffer;
        this.batchWriter = batchWriter;
        this.metrics = metrics;
        this.batchProps = batchProps;
    }

    public Map<String, String> submit(String rawQuery) {
        String query = rawQuery == null ? "" : rawQuery.strip().toLowerCase();
        if (query.isEmpty()) {
            throw new IllegalArgumentException("query must not be blank");
        }

        buffer.add(query);
        metrics.searchRequest();

        if (buffer.size() >= batchProps.getSize()) {
            batchWriter.flush();
        }

        return Map.of("message", "Searched");
    }
}
