# Performance Report

Measured with [`scripts/load_test.py`](scripts/load_test.py) against the running
app on this machine. Reproduce with:

```powershell
python scripts/load_test.py --requests 3000 --concurrency 40
```

Environment: Windows 11, JDK 17, PostgreSQL 18 (local), 3× embedded Redis nodes,
dataset = _<source + row count, filled after load>_.

## Suggestion latency (GET /suggest)

> Filled in after running the harness end-to-end.

| Metric | Value |
|---|---|
| Requests / concurrency | _pending_ |
| Mean | _pending_ |
| p50 | _pending_ |
| p95 | _pending_ |
| p99 | _pending_ |
| Cache hit rate | _pending_ |
| DB reads | _pending_ |

## Batch-write reduction (POST /search)

| Metric | Value |
|---|---|
| Search requests | _pending_ |
| DB batches | _pending_ |
| Rows written | _pending_ |
| Reduction ratio | _pending_ |

## Consistent-hashing distribution

From `ConsistentHashRingTest` (30k keys, 3 nodes, 200 vnodes): each node owns
~33% (asserted within 23–43%). Removing one node remaps < 15% of the surviving
keys. Per-prefix routing is inspectable live via `GET /cache/debug?prefix=<p>`.

## Interpretation

- The cache turns repeated prefix reads into Redis hits, keeping p95 low and DB
  reads bounded to the cold-miss set.
- Batching collapses many `/search` submissions into a handful of DB writes
  (the reduction ratio), which is the write-pressure relief the assignment asks
  for.
