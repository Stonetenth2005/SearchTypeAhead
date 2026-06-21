package com.typeahead.repo;

import com.typeahead.model.Suggestion;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Postgres access: the source of truth for query popularity.
 *
 * <p>Recency decay is applied lazily in SQL. The stored {@code recent_score} is
 * "as of" {@code last_searched}; whenever we rank or upsert we multiply by
 * {@code 0.5 ^ (elapsed / halfLife)}. This means a query that spiked and went
 * quiet fades automatically with no background sweep over the table.
 */
@Repository
public class QueryRepository {

    private final JdbcTemplate jdbc;

    public QueryRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Live-decayed recency term as a SQL fragment over a row's columns. */
    private static final String DECAYED_RECENT =
            "recent_score * power(0.5, " +
            "  EXTRACT(EPOCH FROM (now() - COALESCE(last_searched, now()))) / ?)";

    /** Basic ranking: prefix match ordered by all-time count. */
    public List<Suggestion> suggestByCount(String prefix, int limit) {
        return jdbc.query(
                "SELECT query, total_count::double precision AS score " +
                "FROM queries WHERE query LIKE ? ORDER BY total_count DESC LIMIT ?",
                (rs, i) -> new Suggestion(rs.getString("query"), rs.getDouble("score")),
                prefix + "%", limit);
    }

    /** Enhanced ranking: blended all-time popularity + live-decayed recency. */
    public List<Suggestion> suggestByScore(String prefix, int limit,
                                           double w1, double w2, double halfLifeSeconds) {
        String sql =
                "SELECT query, (? * log(10, total_count + 1) + ? * (" + DECAYED_RECENT + ")) AS score " +
                "FROM queries WHERE query LIKE ? " +
                "ORDER BY score DESC LIMIT ?";
        return jdbc.query(sql,
                (rs, i) -> new Suggestion(rs.getString("query"), rs.getDouble("score")),
                w1, w2, halfLifeSeconds, prefix + "%", limit);
    }

    /** Trending: top queries by live-decayed recency only. */
    public List<Suggestion> topByRecent(int limit, double halfLifeSeconds) {
        String sql =
                "SELECT query, (" + DECAYED_RECENT + ") AS score " +
                "FROM queries WHERE recent_score > 0 " +
                "ORDER BY score DESC LIMIT ?";
        return jdbc.query(sql,
                (rs, i) -> new Suggestion(rs.getString("query"), rs.getDouble("score")),
                halfLifeSeconds, limit);
    }

    /**
     * One batched upsert for all aggregated deltas. For existing rows we first
     * decay the stored recency to "now", then add the new delta; total_count
     * accumulates; last_searched moves to now.
     */
    @Transactional
    public void batchUpsert(Map<String, Long> deltas, double halfLifeSeconds, Instant now) {
        if (deltas.isEmpty()) return;
        Timestamp ts = Timestamp.from(now);
        List<Map.Entry<String, Long>> entries = List.copyOf(deltas.entrySet());

        String sql =
                "INSERT INTO queries (query, total_count, recent_score, last_searched) " +
                "VALUES (?, ?, ?, ?) " +
                "ON CONFLICT (query) DO UPDATE SET " +
                "  total_count = queries.total_count + EXCLUDED.total_count, " +
                "  recent_score = queries.recent_score * power(0.5, " +
                "     EXTRACT(EPOCH FROM (EXCLUDED.last_searched - COALESCE(queries.last_searched, EXCLUDED.last_searched))) / ?" +
                "  ) + EXCLUDED.recent_score, " +
                "  last_searched = EXCLUDED.last_searched";

        jdbc.batchUpdate(sql, entries, entries.size(), (ps, e) -> {
            long delta = e.getValue();
            ps.setString(1, e.getKey());
            ps.setLong(2, delta);
            ps.setDouble(3, delta);      // each search contributes `delta` fresh recency
            ps.setTimestamp(4, ts);
            ps.setDouble(5, halfLifeSeconds);
        });
    }

    public long count() {
        Long n = jdbc.queryForObject("SELECT count(*) FROM queries", Long.class);
        return n == null ? 0 : n;
    }
}
