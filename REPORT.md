# Search Typeahead System — Project Report

A search typeahead (autocomplete) system that suggests popular queries as the
user types, records search submissions, ranks suggestions by **popularity and
recency**, and serves suggestions from a **distributed Redis cache** (routed with
**consistent hashing**) in front of a Postgres source of truth. Search-count
updates are **batched** to avoid a database write per keystroke.

**Stack:** Java 17 · Spring Boot 3.3 · PostgreSQL · 3× Redis (spawned in-process) · plain HTML/CSS/JS UI.

| Suggestions (recency-boosted) | Trending searches |
|---|---|
| ![Suggestions dropdown](docs/screenshots/01-suggestions.png) | ![Trending](docs/screenshots/02-trending.png) |

> After "lonesome dove" was searched repeatedly, the recency-aware ranking lifts
> it above the all-time-popular "london" in both suggestions and trending.

---

## 1. Architecture

### 1.1 Diagram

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

### 1.2 Components

Each unit has one responsibility and a narrow interface, so each is testable in isolation.

| Component | Responsibility |
|---|---|
| `ConsistentHashRing` | Pure ring math (virtual nodes); maps a key → owning node. No Redis. |
| `CacheRouter` | Ring + Jedis pools; the only place that knows Redis. get/put/invalidate/ownerNode. |
| `QueryRepository` | The only place that knows SQL: prefix scan, batched upsert, recency decay. |
| `WriteBuffer` | Thread-safe in-memory aggregation of search counts. No I/O. |
| `BatchWriter` | Scheduled flush: drain buffer → batched upsert → invalidate affected prefixes. |
| `SuggestService` | Read path orchestration: cache → DB on miss → populate cache. |
| `SearchService` | Buffers a submission, returns immediately, triggers size-based flush. |
| `TrendingService` | Top-N by decayed recency, cached with a short TTL. |
| `*Controller` | Thin HTTP adapters for the REST API. |
| `Metrics` | Counters surfaced at `/metrics`. |

### 1.3 Read path (suggestions)

1. Normalize the prefix (trim + lowercase). Blank → `[]` immediately.
2. `CacheRouter` hashes `sugg:<prefix>`, walks the consistent-hash ring to the
   owning Redis node, and does a `GET`.
3. **Hit** → deserialize JSON list, return.
4. **Miss** → `QueryRepository` runs the indexed prefix scan; the result is cached
   with a TTL and returned.

### 1.4 Write path (search submissions)

1. `SearchService` normalizes the query and increments `WriteBuffer`
   (`ConcurrentHashMap<String, LongAdder>`); returns `{"message":"Searched"}`.
2. `BatchWriter` flushes on a timer (2s) **or** when 500 distinct queries are
   buffered: aggregate → **one** batched upsert → invalidate the cache keys for
   every affected prefix → update metrics.

### 1.5 Why these boundaries

- `ConsistentHashRing` is pure logic → unit-tested without infrastructure.
- Redis knowledge is isolated in `CacheRouter`; SQL knowledge in `QueryRepository`.
- Services compose these; controllers stay thin. Changing the cache or storage
  implementation touches one class, not the whole app.

### 1.6 Infrastructure note (no Docker)

The target machine has no Docker, and Redis has no official Windows build. Instead
of `docker-compose`, the app **spawns three real `redis-server` processes**
(ports 6379/6380/6381) at startup via the `embedded-redis` library — genuine
multi-node Redis with explicit, inspectable consistent hashing. Integration tests
use **zonky embedded-postgres** (a real Postgres binary) so they also run without
Docker. Set `redis.embedded=false` to use externally managed Redis instead.

---

## 2. Dataset

### 2.1 Source

**Wikipedia pageview dumps** — `https://dumps.wikimedia.org/other/pageviews/`.
Each hourly dump line is `<domain> <page_title> <view_count> <bytes>`. Page titles
act as search-like queries and view counts as the popularity count, which fits the
assignment's `query, count` input format exactly. The loader keeps English (`en`)
article titles, converts them to queries (underscores → spaces, URL-decoded,
lowercased), filters out namespace/`Main_Page`/list pages, aggregates view counts,
and keeps the top N.

**Loaded for this report:** 2 hourly dumps from 2024-01-01 aggregated to
**1,005,929** distinct queries, of which the **top 200,000** by view count were
loaded (well above the 100k minimum). A reproducible synthetic generator
(`--synthetic`, Zipf-distributed counts) is included as an offline fallback.

### 2.2 Loading instructions

**Prerequisites:** JDK 17+, Maven 3.9+, PostgreSQL (local, port 5432), Python 3.

```powershell
# 1. Create the database + user (prompts for your postgres superuser password)
& "C:\Program Files\PostgreSQL\18\bin\psql.exe" -U postgres -h localhost -p 5432 `
  -c "CREATE USER typeahead WITH PASSWORD 'typeahead';" `
  -c "CREATE DATABASE typeahead OWNER typeahead;"

# 2. Load the dataset (downloads, aggregates, bulk-loads via psql \copy)
python scripts/load_dataset.py --hours 2 --top 200000      # real Wikipedia data
#   or, fully offline / reproducible:
python scripts/load_dataset.py --synthetic --top 150000
```

The loader writes `data/queries.csv`, ensures the schema, truncates, and bulk-loads
with `psql \copy`. Credentials are read from
[`application.yml`](src/main/resources/application.yml) (`spring.datasource`).

### 2.3 Schema

```sql
CREATE TABLE queries (
    query         TEXT PRIMARY KEY,
    total_count   BIGINT           NOT NULL DEFAULT 0,   -- all-time popularity
    recent_score  DOUBLE PRECISION NOT NULL DEFAULT 0,   -- decayed recency, "as of" last_searched
    last_searched TIMESTAMPTZ
);
-- text_pattern_ops makes `query LIKE 'prefix%'` an index range scan:
CREATE INDEX idx_queries_prefix ON queries (query text_pattern_ops);
```

### 2.4 Run

```powershell
mvn spring-boot:run     # the app starts its own 3 Redis nodes; schema auto-created
```

Open **http://localhost:8090**.

---

## 3. API Documentation

Base URL: `http://localhost:8090`

| Method | Path | Purpose | Behaviour |
|---|---|---|---|
| GET | `/suggest?q=<prefix>` | Fetch suggestions | ≤10 prefix matches, sorted by score desc. Empty/missing/no-match → `[]`. Case-insensitive (normalized to lowercase). |
| POST | `/search` | Submit a search | Body `{"query":"..."}` → `{"message":"Searched"}`; buffers a count update. Blank/missing query → `400`. |
| GET | `/trending` | Trending searches | Top queries by decayed recency (short-TTL cached). |
| GET | `/cache/debug?prefix=<p>` | Inspect routing | `{prefix, cacheKey, ownerNode, hit}` — which Redis node owns the key and whether it is currently cached. |
| GET | `/metrics` | Performance counters | Cache hit rate, DB reads, batches, rows written, write-reduction ratio. |

### Examples and sample responses

**Suggestions**
```bash
curl "http://localhost:8090/suggest?q=lon"
```
```json
[
  {"query":"london eye","score":2.4048},
  {"query":"london","score":2.3945},
  {"query":"loni anderson","score":1.8808}
]
```

**Search submission**
```bash
curl -X POST http://localhost:8090/search \
  -H "Content-Type: application/json" -d '{"query":"london"}'
```
```json
{"message":"Searched"}
```

**Cache routing (consistent-hashing evidence)**
```bash
curl "http://localhost:8090/cache/debug?prefix=lon"
```
```json
{"prefix":"lon","cacheKey":"sugg:lon","ownerNode":"localhost:6379","hit":true}
```

**Trending**
```bash
curl "http://localhost:8090/trending"
```
```json
[{"query":"lonesome dove","score":39.97},{"query":"london","score":0.99}]
```

**Metrics**
```bash
curl "http://localhost:8090/metrics"
```
```json
{
  "cacheHits":3644,"cacheMisses":360,"cacheHitRate":0.91,
  "dbReads":360,"dbBatches":4,"rowsWritten":303,
  "searchRequests":3041,"writeReductionRatio":760.25
}
```

---

## 4. Design Choices & Trade-offs

### 4.1 Storage — Postgres + prefix index (vs. in-memory trie)

Postgres is the source of truth. A `text_pattern_ops` index turns
`query LIKE 'prefix%' ORDER BY score DESC LIMIT 10` into a fast index range scan,
cheap even at 200k–1M rows. An in-memory trie would give faster raw reads but
duplicates the source of truth and must be kept in sync with batch writes and
re-scoring — more moving parts for marginal gain, since the cache already absorbs
hot reads. **Trade-off:** slight read latency on cold misses in exchange for one
authoritative store and far simpler consistency.

### 4.2 Cache + consistent hashing — independent Redis nodes (vs. Redis Cluster)

The read path checks Redis first and only falls back to Postgres on a miss, then
populates the cache (TTL 45s). The cache is distributed across **3 Redis nodes**;
a **consistent hash ring with 150 virtual nodes per node** decides ownership of
each prefix key. Virtual nodes keep load balanced; adding/removing a node only
remaps keys in the affected arcs (verified: < 15% churn on node removal). We route
to independent Redis instances **ourselves** rather than using Redis Cluster,
precisely so the consistent-hashing logic is explicit, testable, and inspectable
via `/cache/debug`. **Trade-off:** we implement routing (and fail-open handling)
ourselves, which is the point pedagogically; Redis Cluster would hide it.

### 4.3 Trending / recency — lazy exponential decay in SQL (vs. sliding window)

Each query stores `recent_score` plus `last_searched`. On each search,
`recent_score = recent_score · 0.5^(Δt / H) + delta` (half-life H = 1h). Ranking
blends popularity and recency: `w1·log10(count+1) + w2·decayed_recent`.

- **How recent searches are tracked:** one decayed counter per query, no unbounded history.
- **How recency affects ranking:** the `w2` term lifts recently active queries; `log10` stops all-time giants from permanently burying fresh ones.
- **No permanent over-ranking:** decay is **continuous**, so a short-lived spike fades back toward all-time rank automatically.
- **Cache consistency on rank change:** decay is applied **lazily in SQL at read time** using `last_searched`, so no background sweep is ever needed; freshness is bounded by the cache TTL plus explicit prefix invalidation on each flush.

**Trade-off (freshness vs. latency vs. complexity):** shorter cache TTL = fresher
but lower hit rate; exponential decay is a single multiply vs. the per-bucket
storage a true sliding window requires.

### 4.4 Batch writes — buffer + scheduled flush (vs. synchronous writes)

`/search` never writes to Postgres synchronously. It increments an in-memory
`WriteBuffer` and returns immediately. A scheduled `BatchWriter` flushes every 2s
**or** at 500 distinct queries, issuing **one batched upsert** and invalidating the
affected cache prefixes. Repeated queries are aggregated first, so N searches
collapse into far fewer write operations.

**Failure trade-off (explicit):** if the app crashes before a flush, buffered
increments are lost. This is acceptable for popularity counts, which are
approximate by nature. Mitigations if stronger durability were needed: shorter
flush interval (smaller loss window) or an append-only write-ahead log replayed on
restart. Not implemented here to keep the design simple — a deliberate choice, not
an oversight.

---

## 5. Performance Report

Measured with [`scripts/load_test.py`](scripts/load_test.py) against the running app.

**Environment:** Windows 11, JDK 17, PostgreSQL 18 (local), 3× embedded Redis
nodes, app on port 8090. **Dataset:** Wikipedia pageviews, top 200,000 queries.

### 5.1 Suggestion latency (GET /suggest) — 4000 requests @ concurrency 50

| Metric | Value |
|---|---|
| Mean | 26.1 ms |
| **p50** | **19.7 ms** |
| **p95** | **46.2 ms** |
| p99 | 285.3 ms |
| Max | 657.9 ms |
| **Cache hit rate** | **91.1%** (3643 / 4000) |
| DB reads (cold misses) | 357 |

The p99/max tail is JIT warm-up plus first-touch cold-cache misses; steady-state
p50/p95 reflect cache-served reads.

### 5.2 Batch-write reduction (POST /search) — 3000 submissions

| Metric | Value |
|---|---|
| Search requests | 3000 |
| DB write batches | 1 |
| Rows written | 300 |
| **Reduction** | **3000 requests → 1 batched write (3000×)** |

Cumulative over the run (`/metrics`): 3041 requests → 4 batches
(**writeReductionRatio ≈ 760×**). One observed flush aggregated **29 searches of
the same query into a single upsert** (`Flushed batch: 1 distinct queries (29 searches)`).

### 5.3 Consistent-hashing distribution

- Live routing across all three nodes (`/cache/debug`): `lon → :6379`,
  `new → :6381`, `ind → :6379`, `jap → :6381`, `ber → :6380`.
- `ConsistentHashRingTest` (30k keys, 3 nodes, 200 vnodes): each node owns ~33%
  (within 23–43%); removing one node remaps < 15% of surviving keys.

### 5.4 Recency ranking — before/after

After "lonesome dove" was searched 40×, `/suggest?q=lon` re-ranked it to **#1**,
above all-time-popular "london":

| Query | Score before | Score after |
|---|---|---|
| london | 4.39 | 4.39 |
| lonesome dove | ~1.69 (mid-list) | **81.9 (top)** |

It also leads `/trending`. The boost fades automatically over time (lazy decay).

### 5.5 Interpretation

The distributed cache turns repeated prefix reads into Redis hits (91% here),
keeping p50/p95 low and bounding DB reads to the cold-miss set. Batching collapses
thousands of `/search` submissions into a handful of DB writes — the write-pressure
relief the assignment asks for — at the cost of a small flush-window durability
risk (§4.4).

---

## Appendix — Tests

`mvn test` → **20 passing**:
- **Unit:** consistent-hash distribution & minimal remapping; write-buffer
  aggregation/concurrency; suggest read-path (cache hit/miss, normalization);
  batch flush + invalidation; search submission.
- **Integration (no Docker):** real Postgres via zonky embedded-postgres (prefix
  scan, batch upsert, recency decay, blended ranking); real multi-node Redis via
  embedded-redis (routing, round-trip, invalidation, key spread).
