package com.typeahead.service;

import com.typeahead.cache.CacheRouter;
import com.typeahead.metrics.Metrics;
import com.typeahead.model.Suggestion;
import com.typeahead.repo.QueryRepository;
import com.typeahead.score.ScoreConfig;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;

/**
 * Read path for typeahead suggestions: check the distributed cache first, fall
 * back to Postgres on a miss and populate the cache.
 */
@Service
public class SuggestService {

    private static final int LIMIT = 10;

    private final CacheRouter cache;
    private final QueryRepository repo;
    private final ScoreConfig score;
    private final Metrics metrics;

    public SuggestService(CacheRouter cache, QueryRepository repo, ScoreConfig score, Metrics metrics) {
        this.cache = cache;
        this.repo = repo;
        this.score = score;
        this.metrics = metrics;
    }

    /** Normalize the raw prefix; blank/null yields no suggestions. */
    static String normalize(String raw) {
        return raw == null ? "" : raw.strip().toLowerCase();
    }

    public List<Suggestion> suggest(String rawPrefix) {
        String prefix = normalize(rawPrefix);
        if (prefix.isEmpty()) {
            return List.of();
        }

        Optional<List<Suggestion>> cached = cache.getSuggestions(prefix);
        if (cached.isPresent()) {
            metrics.cacheHit();
            return cached.get();
        }

        metrics.cacheMiss();
        metrics.dbRead();
        List<Suggestion> results = score.isEnhancedRanking()
                ? repo.suggestByScore(prefix, LIMIT, score.getW1(), score.getW2(), score.getHalfLifeSeconds())
                : repo.suggestByCount(prefix, LIMIT);

        cache.putSuggestions(prefix, results, score.getCacheTtlSeconds());
        return results;
    }
}
