package com.typeahead.repo;

import com.typeahead.model.Suggestion;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import org.junit.jupiter.api.*;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ScriptUtils;

import javax.sql.DataSource;
import java.sql.Connection;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Real Postgres via zonky embedded-postgres (no Docker needed). */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class QueryRepositoryIT {

    private EmbeddedPostgres pg;
    private JdbcTemplate jdbc;
    private QueryRepository repo;

    @BeforeAll
    void startDb() throws Exception {
        pg = EmbeddedPostgres.start();
        DataSource ds = pg.getPostgresDatabase();
        jdbc = new JdbcTemplate(ds);
        try (Connection c = ds.getConnection()) {
            ScriptUtils.executeSqlScript(c, new ClassPathResource("schema.sql"));
        }
        repo = new QueryRepository(jdbc);
    }

    @AfterAll
    void stopDb() throws Exception {
        if (pg != null) pg.close();
    }

    @BeforeEach
    void seed() {
        jdbc.update("TRUNCATE queries");
        jdbc.update("INSERT INTO queries(query,total_count) VALUES ('iphone',100000)");
        jdbc.update("INSERT INTO queries(query,total_count) VALUES ('iphone 15',85000)");
        jdbc.update("INSERT INTO queries(query,total_count) VALUES ('iphone charger',60000)");
        jdbc.update("INSERT INTO queries(query,total_count) VALUES ('java tutorial',40000)");
    }

    @Test
    void suggestByCountReturnsPrefixMatchesInCountOrder() {
        List<Suggestion> s = repo.suggestByCount("iph", 10);
        assertEquals(List.of("iphone", "iphone 15", "iphone charger"),
                s.stream().map(Suggestion::query).toList());
    }

    @Test
    void suggestByCountNoMatchIsEmpty() {
        assertTrue(repo.suggestByCount("zzz", 10).isEmpty());
    }

    @Test
    void suggestByCountRespectsLimit() {
        assertEquals(2, repo.suggestByCount("iph", 2).size());
    }

    @Test
    void batchUpsertIncrementsExistingAndInsertsNew() {
        repo.batchUpsert(Map.of("iphone", 5L, "new query", 3L), 3600, Instant.now());

        Long iphone = jdbc.queryForObject(
                "SELECT total_count FROM queries WHERE query='iphone'", Long.class);
        Long created = jdbc.queryForObject(
                "SELECT total_count FROM queries WHERE query='new query'", Long.class);
        assertEquals(100005L, iphone);
        assertEquals(3L, created);
    }

    @Test
    void recencyDrivesTrendingAndDecaysOverTime() {
        // Fresh search now -> recent_score becomes positive, appears in trending.
        repo.batchUpsert(Map.of("java tutorial", 10L), 3600, Instant.now());
        List<Suggestion> trendingNow = repo.topByRecent(5, 3600);
        assertEquals("java tutorial", trendingNow.get(0).query());
        double scoreNow = trendingNow.get(0).score();

        // Same stored score but evaluated with a tiny half-life -> decays to ~0.
        List<Suggestion> trendingDecayed = repo.topByRecent(5, 0.001);
        double scoreDecayed = trendingDecayed.isEmpty() ? 0 : trendingDecayed.get(0).score();
        assertTrue(scoreDecayed < scoreNow,
                "decayed score (" + scoreDecayed + ") should be below fresh score (" + scoreNow + ")");
    }

    @Test
    void enhancedRankingBlendsCountAndRecency() {
        // Give a lower-count query strong recency; it should outrank a higher-count one.
        repo.batchUpsert(Map.of("iphone charger", 500L), 3600, Instant.now());
        List<Suggestion> ranked = repo.suggestByScore("iph", 10, 1.0, 5.0, 3600);
        assertEquals("iphone charger", ranked.get(0).query());
    }
}
