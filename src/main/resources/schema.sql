-- Source of truth for query popularity.
-- total_count  : all-time popularity (drives the basic 60% ranking)
-- recent_score : decayed recency signal, "as of" last_searched (drives the 20% recency feature)
-- Decay is applied lazily in SQL at read time using last_searched, so we never
-- have to sweep every row on a timer.
CREATE TABLE IF NOT EXISTS queries (
    query         TEXT PRIMARY KEY,
    total_count   BIGINT           NOT NULL DEFAULT 0,
    recent_score  DOUBLE PRECISION NOT NULL DEFAULT 0,
    last_searched TIMESTAMPTZ
);

-- text_pattern_ops makes `query LIKE 'prefix%'` an index range scan even on the
-- default (non-C) collation. This is what keeps prefix lookups fast.
CREATE INDEX IF NOT EXISTS idx_queries_prefix
    ON queries (query text_pattern_ops);
