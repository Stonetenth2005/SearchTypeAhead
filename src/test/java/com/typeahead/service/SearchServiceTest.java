package com.typeahead.service;

import com.typeahead.config.BatchProperties;
import com.typeahead.metrics.Metrics;
import com.typeahead.write.BatchWriter;
import com.typeahead.write.WriteBuffer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;

class SearchServiceTest {

    WriteBuffer buffer;
    BatchWriter batchWriter;
    Metrics metrics;
    BatchProperties props;
    SearchService service;

    @BeforeEach
    void setUp() {
        buffer = new WriteBuffer();
        batchWriter = mock(BatchWriter.class);
        metrics = new Metrics();
        props = new BatchProperties();
        props.setSize(3);
        service = new SearchService(buffer, batchWriter, metrics, props);
    }

    @Test
    void blankQueryRejected() {
        assertThrows(IllegalArgumentException.class, () -> service.submit("  "));
        assertThrows(IllegalArgumentException.class, () -> service.submit(null));
    }

    @Test
    void submitBuffersAndReturnsSearched() {
        var resp = service.submit("  IPhone ");
        assertEquals("Searched", resp.get("message"));
        assertEquals(1, buffer.size());
        assertEquals(1L, metrics.snapshot().get("searchRequests"));
        verify(batchWriter, never()).flush();
    }

    @Test
    void reachingSizeThresholdTriggersFlush() {
        service.submit("a");
        service.submit("b");
        verify(batchWriter, never()).flush();
        service.submit("c");           // size == 3 == threshold
        verify(batchWriter, times(1)).flush();
    }
}
