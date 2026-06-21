# Search Typeahead System

A search typeahead (autocomplete) system: it suggests popular queries as you
type, records search submissions, ranks suggestions by popularity **and**
recency, and serves suggestions from a **distributed Redis cache** routed with
**consistent hashing** in front of a Postgres source of truth. Search-count
updates are **batched** to avoid a DB write per keystroke.

Built with **Java 17 + Spring Boot**, **Postgres**, and **real multi-node Redis**
(spawned in-process — no Docker required).

| Suggestions (recency-boosted) | Trending searches |
|---|---|
| ![Suggestions dropdown](docs/screenshots/01-suggestions.png) | ![Trending](docs/screenshots/02-trending.png) |

> Above: after searching "lonesome dove" repeatedly, the recency-aware ranking
> lifts it above the all-time-popular "london" in both suggestions and trending.

---

## 1. Features → assignment rubric

| Rubric component | Where |
|---|---|
| Dataset ingestion (≥100k) | [`scripts/load_dataset.py`](scripts/load_dataset.py) (Wikipedia pageviews) |
| Suggestion API, ≤10, prefix, count-sorted | [`SuggestService`](src/main/java/com/typeahead/service/SuggestService.java) + [`/suggest`](src/main/java/com/typeahead/web/SuggestController.java) |
| Search submission + count update | [`SearchService`](src/main/java/com/typeahead/service/SearchService.java), [`/search`](src/main/java/com/typeahead/web/SearchController.java) |
| Cache before primary store, with TTL | [`CacheRouter`](src/main/java/com/typeahead/cache/CacheRouter.java) |
| Distributed cache + **consistent hashing** | [`ConsistentHashRing`](src/main/java/com/typeahead/cache/ConsistentHashRing.java) + 3 Redis nodes |
| **Trending / recency** (20%) | [`TrendingService`](src/main/java/com/typeahead/service/TrendingService.java) + decay in [`QueryRepository`](src/main/java/com/typeahead/repo/QueryRepository.java) |
| **Batch writes** (20%) | [`WriteBuffer`](src/main/java/com/typeahead/write/WriteBuffer.java) + [`BatchWriter`](src/main/java/com/typeahead/write/BatchWriter.java) |
| UI (debounce, dropdown, trending, keyboard) | [`src/main/resources/static/`](src/main/resources/static/) |
| Metrics (hit rate, read/write counts) | [`/metrics`](src/main/java/com/typeahead/web/MetricsController.java) |

---

## 2. Prerequisites

- **JDK 17+** and **Maven 3.9+**
- **PostgreSQL** running locally (this project targets v18 on port 5432)
- **Python 3** (only for the dataset loader and load test; uses stdlib + `psql`)

> Redis is **not** required as a separate install — the app spawns three real
> `redis-server` processes on ports 6379/6380/6381 at startup via the
> `embedded-redis` library. Set `redis.embedded=false` in `application.yml` to
> use externally managed Redis instead.

---

## 3. Setup

### 3.1 Create the database + user

Run once (you'll be prompted for your `postgres` superuser password):

```powershell
& "C:\Program Files\PostgreSQL\18\bin\psql.exe" -U postgres -h localhost -p 5432 `
  -c "CREATE USER typeahead WITH PASSWORD 'typeahead';" `
  -c "CREATE DATABASE typeahead OWNER typeahead;"
```

The app reads these credentials from [`application.yml`](src/main/resources/application.yml)
(`spring.datasource`). Change them there if you use different ones.

### 3.2 Load the dataset (≥100k queries)

```powershell
# Real data (Wikipedia pageviews, top 200k titles by views):
python scripts/load_dataset.py --hours 2 --top 200000

# Or fully offline / reproducible synthetic data:
python scripts/load_dataset.py --synthetic --top 150000
```

The loader writes `data/queries.csv` and bulk-loads it with `psql \copy`.

### 3.3 Run

```powershell
mvn spring-boot:run
```

Open **http://localhost:8090**. The schema is created automatically on startup.

---

## 4. API

| Method | Path | Purpose | Behaviour |
|---|---|---|---|
| GET | `/suggest?q=<prefix>` | Fetch suggestions | ≤10 prefix matches, sorted by score desc. Empty/missing/no-match → `[]`. Case-insensitive. |
| POST | `/search` | Submit a search | Body `{"query":"..."}` → `{"message":"Searched"}`; buffers a count update. Blank → 400. |
| GET | `/trending` | Trending searches | Top queries by decayed recency. |
| GET | `/cache/debug?prefix=<p>` | Inspect routing | `{prefix, cacheKey, ownerNode, hit}` — which Redis node owns the key + hit/miss. |
| GET | `/metrics` | Performance counters | Cache hit rate, DB reads, batches, rows written, write-reduction ratio. |

**Examples**

```bash
curl "http://localhost:8090/suggest?q=ip"
curl -X POST http://localhost:8090/search -H "Content-Type: application/json" -d "{\"query\":\"iphone\"}"
curl "http://localhost:8090/cache/debug?prefix=ip"
curl "http://localhost:8090/trending"
curl "http://localhost:8090/metrics"
```

---

## 5. Design choices & trade-offs (viva-ready)

See [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md) for the full diagram and rationale. Key decisions:

**Storage.** Postgres is the source of truth. A `text_pattern_ops` index makes
`query LIKE 'prefix%'` a fast index range scan, so prefix lookups are cheap even
at 100k–1M rows. Considered an in-memory trie (faster reads) but it duplicates
the source of truth and must be kept in sync with batch writes — more moving
parts for marginal gain here.

**Cache + consistent hashing.** The suggestion read path checks Redis first and
only falls back to Postgres on a miss, then populates the cache (TTL 45s). The
cache is **distributed across 3 Redis nodes**; a **consistent hash ring with 150
virtual nodes per node** decides which node owns each prefix key. Virtual nodes
keep the load balanced, and adding/removing a node only remaps the keys in the
affected arcs (verified in [`ConsistentHashRingTest`](src/test/java/com/typeahead/cache/ConsistentHashRingTest.java)).
We route to independent Redis instances ourselves (rather than using Redis
Cluster) precisely so the consistent-hashing logic is explicit and inspectable
via `/cache/debug`.

**Trending / recency.** Each query stores a `recent_score` plus `last_searched`.
Recency uses **exponential time decay** (half-life 1h): on each search,
`recent_score = recent_score · 0.5^(Δt / H) + delta`. Ranking blends popularity
and recency: `w1·log10(count+1) + w2·decayed_recent`. `log10` stops all-time
giants from permanently burying fresh queries; continuous decay means a
short-lived spike **fades back automatically** with no background sweep —
because decay is applied **lazily in SQL** at read time using `last_searched`.
Trade-off: freshness vs latency is tuned by the cache TTL (shorter = fresher,
lower hit rate); decay is one multiply vs. the per-bucket storage a true sliding
window needs.

**Batch writes.** `/search` never writes to Postgres synchronously. It increments
an in-memory `WriteBuffer` (`ConcurrentHashMap` + `LongAdder`) and returns
immediately. A scheduled `BatchWriter` flushes every 2s **or** when 500 distinct
queries are buffered, issuing **one batched upsert** and invalidating the cache
prefixes whose rankings changed. Repeated queries are aggregated first, so N
searches collapse into far fewer write ops (see `/metrics`
`writeReductionRatio`). **Failure trade-off:** if the app crashes before a flush,
buffered increments are lost — acceptable for popularity counts (approximate by
nature). Mitigations: smaller interval, or an append-only WAL; not implemented to
keep the design simple, but discussed here intentionally.

---

## 6. Tests

```powershell
mvn test
```

- **Unit:** consistent-hash distribution & minimal remapping, write-buffer
  aggregation/concurrency, suggest read-path (cache hit/miss, normalization),
  batch flush + invalidation, search submission.
- **Integration (no Docker):** real Postgres via `zonky embedded-postgres`
  (prefix scan, batch upsert, recency decay, blended ranking); real multi-node
  Redis via `embedded-redis` (routing, round-trip, invalidation, spread).

---

## 7. Performance

Run the harness against a running app:

```powershell
python scripts/load_test.py --requests 3000 --concurrency 40
```

Recorded results are in [`PERFORMANCE.md`](PERFORMANCE.md).

---

## 8. Project layout

```
src/main/java/com/typeahead/
  cache/   ConsistentHashRing, CacheRouter      # distributed cache + hashing
  repo/    QueryRepository                       # Postgres prefix scan + batch upsert
  write/   WriteBuffer, BatchWriter              # batched search-count updates
  service/ SuggestService, SearchService, TrendingService
  web/     *Controller, GlobalExceptionHandler   # REST API
  config/  Redis pools, embedded Redis manager, properties
  score/   ScoreConfig                           # ranking weights + decay
  metrics/ Metrics                               # counters for /metrics
src/main/resources/static/                       # HTML/CSS/JS UI
scripts/                                         # dataset loader + load test
docs/                                            # architecture + specs/plans
```
