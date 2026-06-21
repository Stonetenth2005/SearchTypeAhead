package com.typeahead.service;

import com.typeahead.cache.CacheRouter;
import com.typeahead.metrics.Metrics;
import com.typeahead.model.Suggestion;
import com.typeahead.repo.QueryRepository;
import com.typeahead.score.ScoreConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;

class SuggestServiceTest {

    CacheRouter cache;
    QueryRepository repo;
    ScoreConfig score;
    Metrics metrics;
    SuggestService service;

    @BeforeEach
    void setUp() {
        cache = mock(CacheRouter.class);
        repo = mock(QueryRepository.class);
        metrics = new Metrics();
        score = new ScoreConfig();
        score.setEnhancedRanking(true);
        service = new SuggestService(cache, repo, score, metrics);
    }

    @Test
    void blankPrefixReturnsEmptyWithoutTouchingCacheOrDb() {
        assertTrue(service.suggest("   ").isEmpty());
        assertTrue(service.suggest(null).isEmpty());
        verifyNoInteractions(cache, repo);
    }

    @Test
    void normalizesPrefixBeforeLookup() {
        when(cache.getSuggestions("iphone")).thenReturn(Optional.of(List.of()));
        service.suggest("  IPhone ");
        verify(cache).getSuggestions("iphone");
    }

    @Test
    void cacheHitSkipsDb() {
        var cached = List.of(new Suggestion("iphone", 100000));
        when(cache.getSuggestions("iph")).thenReturn(Optional.of(cached));

        var result = service.suggest("iph");

        assertEquals(cached, result);
        verifyNoInteractions(repo);
        assertEquals(1L, metrics.snapshot().get("cacheHits"));
    }

    @Test
    void cacheMissFallsBackToDbAndPopulatesCache() {
        var fromDb = List.of(new Suggestion("iphone", 12.3));
        when(cache.getSuggestions("iph")).thenReturn(Optional.empty());
        when(repo.suggestByScore(eq("iph"), eq(10), anyDouble(), anyDouble(), anyDouble()))
                .thenReturn(fromDb);

        var result = service.suggest("iph");

        assertEquals(fromDb, result);
        verify(cache).putSuggestions("iph", fromDb, score.getCacheTtlSeconds());
        assertEquals(1L, metrics.snapshot().get("cacheMisses"));
        assertEquals(1L, metrics.snapshot().get("dbReads"));
    }

    @Test
    void basicRankingUsesCountQuery() {
        score.setEnhancedRanking(false);
        when(cache.getSuggestions("iph")).thenReturn(Optional.empty());
        when(repo.suggestByCount("iph", 10)).thenReturn(List.of());

        service.suggest("iph");

        verify(repo).suggestByCount("iph", 10);
        verify(repo, never()).suggestByScore(any(), anyInt(), anyDouble(), anyDouble(), anyDouble());
    }
}
