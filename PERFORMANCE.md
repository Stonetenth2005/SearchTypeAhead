# Performance Report

Measured with [`scripts/load_test.py`](scripts/load_test.py) against the running
app on this machine. Reproduce with:

```powershell
python scripts/load_test.py --requests 4000 --concurrency 50 --search-burst 3000
```

**Environment:** Windows 11, JDK 17, PostgreSQL 18 (local, port 5432), 3× embedded
Redis nodes (ports 6379/6380/6381), app on port 8090.
**Dataset:** Wikipedia pageviews (2024-01-01, 2 hourly dumps aggregated), top
**200,000** queries by view count.

## Suggestion latency (GET /suggest)

4000 requests at concurrency 50, prefixes drawn from a 300-prefix pool (repeats
warm the cache, as in real traffic):

| Metric | Value |
|---|---|
| Requests / concurrency | 4000 / 50 |
| Mean | 26.1 ms |
| **p50** | **19.7 ms** |
| **p95** | **46.2 ms** |
| p99 | 285.3 ms |
| Max | 657.9 ms |
| **Cache hit rate** | **91.1%** (3643 / 4000) |
| DB reads (cold misses) | 357 |

The p99/max tail is JIT warm-up and cold-cache misses on first touch of a prefix;
the steady-state p50/p95 reflect cache-served reads.

## Batch-write reduction (POST /search)

3000 `/search` submissions over a 300-query pool (heavy repeats → aggregation):

| Metric | Value |
|---|---|
| Search requests | 3000 |
| DB write batches | 1 |
| Rows written | 300 |
| **Reduction** | **3000 requests → 1 batched write (3000× fewer write ops)** |

Cumulative across the whole run (`/metrics`): 3041 search requests collapsed into
4 batches → **writeReductionRatio ≈ 760×**. A single observed flush aggregated
**29 searches of the same query into one upsert** (app log:
`Flushed batch: 1 distinct queries (29 searches)`).

## Consistent-hashing distribution

- Live routing across all three nodes, observed via `/cache/debug`:
  `lon → :6379`, `new → :6381`, `ind → :6379`, `jap → :6381`, `ber → :6380`.
- `ConsistentHashRingTest` (30k keys, 3 nodes, 200 vnodes): each node owns ~33%
  (asserted within 23–43%); removing one node remaps < 15% of surviving keys.

## Recency ranking — before/after (proof the 20% feature works)

After submitting "lonesome dove" 40 times, `/suggest?q=lon` re-ranked it from
buried to **#1**, above the all-time-popular "london":

| Query | Score before | Score after |
|---|---|---|
| london | 4.39 | 4.39 |
| lonesome dove | ~1.69 (mid-list) | **81.9 (top)** |

It also leads `/trending` (score 39.97). Because decay is applied lazily in SQL,
that boost fades automatically as time passes without further searches.

## Interpretation

- The distributed cache turns repeated prefix reads into Redis hits (91% here),
  keeping p50/p95 low and bounding DB reads to the cold-miss set.
- Batching collapses thousands of `/search` submissions into a handful of DB
  writes — the write-pressure relief the assignment asks for — at the cost of a
  small flush-window durability risk (discussed in the README).
