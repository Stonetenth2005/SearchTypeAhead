package com.typeahead.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.typeahead.cache.CacheRouter;
import com.typeahead.config.BatchProperties;
import com.typeahead.model.Suggestion;
import com.typeahead.repo.QueryRepository;
import com.typeahead.score.ScoreConfig;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;

/**
 * Trending searches: top queries by live-decayed recency. Cached in Redis under
 * a single key with a short TTL so the list stays fresh as rankings change.
 */
@Service
public class TrendingService {

    private static final String CACHE_KEY = "trending";

    private final CacheRouter cache;
    private final QueryRepository repo;
    private final ScoreConfig score;
    private final BatchProperties batchProps;
    private final ObjectMapper mapper = new ObjectMapper();
    private final TypeReference<List<Suggestion>> listType = new TypeReference<>() {};

    public TrendingService(CacheRouter cache, QueryRepository repo, ScoreConfig score,
                           BatchProperties batchProps) {
        this.cache = cache;
        this.repo = repo;
        this.score = score;
        this.batchProps = batchProps;
    }

    public List<Suggestion> trending() {
        Optional<String> cached = cache.getRaw(CACHE_KEY);
        if (cached.isPresent()) {
            try {
                return mapper.readValue(cached.get(), listType);
            } catch (Exception ignored) {
                // fall through to DB on deserialize error
            }
        }

        List<Suggestion> results = repo.topByRecent(batchProps.getTrendingLimit(), score.getHalfLifeSeconds());
        try {
            cache.putRaw(CACHE_KEY, mapper.writeValueAsString(results), batchProps.getTrendingTtlSeconds());
        } catch (Exception ignored) {
        }
        return results;
    }
}
