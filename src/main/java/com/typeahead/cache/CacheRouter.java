package com.typeahead.cache;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.typeahead.config.RedisProperties;
import com.typeahead.model.Suggestion;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import redis.clients.jedis.Jedis;
import redis.clients.jedis.JedisPool;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The distributed cache facade. Owns the consistent-hash ring over the Redis
 * node ids and routes every key to its owning node. Values are JSON-encoded
 * suggestion lists.
 *
 * <p>Key scheme: {@code sugg:<prefix>} for suggestion lists, plus arbitrary keys
 * (e.g. {@code trending}) for other cached payloads.
 */
@Component
public class CacheRouter {

    private static final Logger log = LoggerFactory.getLogger(CacheRouter.class);
    private static final String SUGG_PREFIX = "sugg:";

    private final Map<String, JedisPool> pools;
    private final ConsistentHashRing ring;
    private final ObjectMapper mapper = new ObjectMapper();
    private final TypeReference<List<Suggestion>> listType = new TypeReference<>() {};

    public CacheRouter(Map<String, JedisPool> jedisPools, RedisProperties props) {
        this.pools = jedisPools;
        this.ring = new ConsistentHashRing(jedisPools.keySet(), props.getVnodes());
    }

    /** Node id that owns this cache key (used by /cache/debug and invalidation). */
    public String ownerNode(String cacheKey) {
        return ring.getNode(cacheKey);
    }

    private JedisPool poolFor(String cacheKey) {
        return pools.get(ownerNode(cacheKey));
    }

    // ---- suggestion lists -------------------------------------------------

    public Optional<List<Suggestion>> getSuggestions(String prefix) {
        String key = SUGG_PREFIX + prefix;
        try (Jedis j = poolFor(key).getResource()) {
            String json = j.get(key);
            if (json == null) return Optional.empty();
            return Optional.of(mapper.readValue(json, listType));
        } catch (Exception e) {
            log.warn("cache get failed for {}: {}", key, e.toString());
            return Optional.empty();   // fail open -> fall back to DB
        }
    }

    public void putSuggestions(String prefix, List<Suggestion> suggestions, int ttlSeconds) {
        String key = SUGG_PREFIX + prefix;
        try (Jedis j = poolFor(key).getResource()) {
            j.setex(key, ttlSeconds, mapper.writeValueAsString(suggestions));
        } catch (Exception e) {
            log.warn("cache put failed for {}: {}", key, e.toString());
        }
    }

    public boolean suggestionsCached(String prefix) {
        String key = SUGG_PREFIX + prefix;
        try (Jedis j = poolFor(key).getResource()) {
            return j.exists(key);
        } catch (Exception e) {
            return false;
        }
    }

    /** Delete cached suggestion lists for the given prefixes (on rank change). */
    public void invalidate(Collection<String> prefixes) {
        for (String prefix : prefixes) {
            String key = SUGG_PREFIX + prefix;
            try (Jedis j = poolFor(key).getResource()) {
                j.del(key);
            } catch (Exception e) {
                log.warn("cache invalidate failed for {}: {}", key, e.toString());
            }
        }
    }

    // ---- generic JSON payloads (e.g. trending) ----------------------------

    public Optional<String> getRaw(String key) {
        try (Jedis j = poolFor(key).getResource()) {
            return Optional.ofNullable(j.get(key));
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    public void putRaw(String key, String value, int ttlSeconds) {
        try (Jedis j = poolFor(key).getResource()) {
            j.setex(key, ttlSeconds, value);
        } catch (Exception e) {
            log.warn("cache putRaw failed for {}: {}", key, e.toString());
        }
    }
}
