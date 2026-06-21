package com.typeahead.write;

import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class WriteBufferTest {

    @Test
    void aggregatesAndResets() {
        var buf = new WriteBuffer();
        buf.add("iphone");
        buf.add("iphone");
        buf.add("iphone");
        buf.add("java");
        Map<String, Long> drained = buf.drainAndReset();
        assertEquals(3L, drained.get("iphone"));
        assertEquals(1L, drained.get("java"));
        assertEquals(0, buf.size());
        assertTrue(buf.drainAndReset().isEmpty());
    }

    @Test
    void concurrentAddsArePreserved() throws Exception {
        var buf = new WriteBuffer();
        int threads = 50, perThread = 1000;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        for (int t = 0; t < threads; t++) {
            pool.submit(() -> {
                try {
                    start.await();
                    for (int i = 0; i < perThread; i++) buf.add("q");
                } catch (InterruptedException ignored) {
                }
            });
        }
        start.countDown();
        pool.shutdown();
        assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS));
        assertEquals((long) threads * perThread, buf.drainAndReset().get("q"));
    }

    @Test
    void prefixesAreDerivedAndCapped() {
        Set<String> p = WriteBuffer.prefixesOf("iPhone", 12);
        assertEquals(Set.of("i", "ip", "iph", "ipho", "iphon", "iphone"), p);

        Set<String> capped = WriteBuffer.prefixesOf("abcdefghijklmnop", 3);
        assertEquals(Set.of("a", "ab", "abc"), capped);
    }
}
