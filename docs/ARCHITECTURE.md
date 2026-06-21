# Architecture

## Overview

```
                            ┌──────────────────────────────────────────┐
                            │              Browser (static UI)           │
                            │  debounced /suggest · /search · /trending  │
                            └───────────────┬────────────────────────────┘
                                            │ HTTP (JSON)
                            ┌───────────────▼────────────────────────────┐
                            │              Spring Boot app                │
                            │                                             │
  GET /suggest ───────────►│  SuggestService                             │
                            │     1. CacheRouter.get(prefix) ───────┐     │
                            │     2. on miss: QueryRepository ──┐    │     │
                            │     3. populate cache             │    │     │
                            │                                   │    │     │
  POST /search ───────────►│  SearchService → WriteBuffer       │    │     │
                            │        (in-memory aggregation)    │    │     │
                            │              │                     │    │     │
                            │   @Scheduled BatchWriter ─────────┤    │     │
                            │     drain → batched upsert         │    │     │
                            │     → invalidate cache prefixes ───┼────┤     │
                            │                                   │    │     │
  GET /trending ──────────►│  TrendingService (cached, short TTL)│   │     │
  GET /cache/debug ───────►│  CacheRouter.ownerNode / exists    │   │     │
  GET /metrics ───────────►│  Metrics                           │   │     │
                            └────────────────────┬──────────────┘   │     │
                                                 │ JDBC             │ consistent
                                    ┌────────────▼─────────┐        │ hashing
                                    │      PostgreSQL       │        │
                                    │   queries (source of  │   ┌────▼─────┬──────────┬──────────┐
                                    │   truth, prefix index)│   │ Redis 0  │ Redis 1  │ Redis 2  │
                                    └───────────────────────┘   │  :6379   │  :6380   │  :6381   │
                                                                └──────────┴──────────┴──────────┘
                                                                 distributed suggestion cache
```

## Read path (suggestions)

1. Normalize the prefix (trim + lowercase). Blank → `[]` immediately.
2. `CacheRouter` hashes `sugg:<prefix>`, walks the consistent-hash ring to the
   owning Redis node, and does a `GET`.
3. **Hit** → deserialize JSON list, return. (`Metrics.cacheHit`)
4. **Miss** → `QueryRepository` runs the indexed prefix scan, the result is
   cached with a TTL, and returned. (`Metrics.cacheMiss` + `dbRead`)

## Write path (search submissions)

1. `SearchService` normalizes the query and increments `WriteBuffer`
   (`ConcurrentHashMap<String, LongAdder>`); returns `{"message":"Searched"}`.
2. `BatchWriter` flushes on a timer (2s) or when the buffer hits 500 distinct
   queries:
   - `drainAndReset()` → aggregated `Map<query, delta>`
   - **one** batched `INSERT … ON CONFLICT … DO UPDATE` upsert
   - invalidate the suggestion-cache keys for every affected prefix
   - update `Metrics` (batches, rows written)

## Consistent hashing

`ConsistentHashRing` places each node at 150 positions on a 64-bit ring
(`MD5(node#i)`). A key's owner is the first vnode clockwise from `MD5(key)`.

- **Even load:** 150 vnodes/node keeps each physical node's share close to `1/N`
  (test asserts each of 3 nodes gets 33% ± a few %).
- **Minimal remapping:** removing a node only moves keys that lived on *its* arcs;
  keys on surviving nodes stay put (test asserts < 15% churn).
- **Inspectable:** `GET /cache/debug?prefix=ip` reports the owning node and hit/miss.

## Ranking & recency

Stored per query: `total_count`, `recent_score`, `last_searched`.

- **Basic (60%):** `ORDER BY total_count DESC`.
- **Enhanced (20%):** `ORDER BY w1·log10(total_count+1) + w2·decayed_recent`.
- **Decay** is applied lazily in SQL:
  `decayed_recent = recent_score · 0.5 ^ (age_seconds / halfLife)`.
  No background job sweeps the table; a query that stops being searched fades on
  its own the next time it is ranked.

## Why these boundaries

Each unit has one job and a narrow interface, so each is testable in isolation:

- `ConsistentHashRing` — pure ring math, no Redis. Unit-tested.
- `CacheRouter` — ring + Jedis pools; the only place that knows Redis.
- `QueryRepository` — the only place that knows SQL.
- `WriteBuffer` — thread-safe aggregation, no I/O.
- `BatchWriter` — orchestrates flush; depends on the three above via interfaces.
- Services compose these; controllers are thin HTTP adapters.

## Failure modes (discussed)

- **Crash before flush:** buffered counts are lost. Acceptable for approximate
  popularity; mitigate with a shorter interval or a WAL.
- **Redis node down:** cache ops fail open (`CacheRouter` catches and falls back
  to Postgres), so suggestions still work, just slower for the affected arc.
- **Cache staleness:** bounded by TTL and by explicit invalidation on flush.
