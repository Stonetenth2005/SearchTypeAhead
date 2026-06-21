package com.typeahead.cache;

import com.typeahead.config.RedisProperties;
import com.typeahead.model.Suggestion;
import org.junit.jupiter.api.*;
import redis.clients.jedis.JedisPool;
import redis.clients.jedis.JedisPoolConfig;
import redis.embedded.RedisServer;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Real multi-node Redis via embedded-redis (no Docker needed). */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CacheRouterIT {

    private static final int[] PORTS = {16401, 16402, 16403};

    private final List<RedisServer> servers = new ArrayList<>();
    private Map<String, JedisPool> pools;
    private CacheRouter router;

    @BeforeAll
    void start() throws Exception {
        pools = new LinkedHashMap<>();
        for (int port : PORTS) {
            RedisServer s = RedisServer.newRedisServer().port(port).build();
            s.start();
            servers.add(s);
            pools.put("localhost:" + port, new JedisPool(new JedisPoolConfig(), "localhost", port, 2000));
        }
        RedisProperties props = new RedisProperties();
        props.setVnodes(150);
        router = new CacheRouter(pools, props);
    }

    @AfterAll
    void stop() {
        pools.values().forEach(JedisPool::close);
        servers.forEach(s -> {
            try { s.stop(); } catch (Exception ignored) {}
        });
    }

    @Test
    void putThenGetRoundTrips() {
        var list = List.of(new Suggestion("iphone", 100000), new Suggestion("iphone 15", 85000));
        router.putSuggestions("iph", list, 30);
        var got = router.getSuggestions("iph");
        assertTrue(got.isPresent());
        assertEquals(list, got.get());
    }

    @Test
    void missReturnsEmpty() {
        assertTrue(router.getSuggestions("no-such-prefix-xyz").isEmpty());
    }

    @Test
    void ownerNodeIsStableAndValid() {
        String n1 = router.ownerNode("sugg:iph");
        String n2 = router.ownerNode("sugg:iph");
        assertEquals(n1, n2);
        assertTrue(pools.containsKey(n1));
    }

    @Test
    void invalidateRemovesKey() {
        router.putSuggestions("java", List.of(new Suggestion("java", 1)), 30);
        assertTrue(router.suggestionsCached("java"));
        router.invalidate(List.of("java"));
        assertFalse(router.suggestionsCached("java"));
    }

    @Test
    void keysSpreadAcrossMultipleNodes() {
        // With 3 nodes and many keys, more than one node should be used.
        long distinct = java.util.stream.IntStream.range(0, 300)
                .mapToObj(i -> router.ownerNode("sugg:k" + i))
                .distinct().count();
        assertTrue(distinct >= 2, "expected keys spread across nodes, got " + distinct);
    }
}
