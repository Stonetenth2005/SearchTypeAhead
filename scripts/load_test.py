#!/usr/bin/env python3
"""
Performance harness for the Search Typeahead API.

Measures suggestion latency (p50/p95/p99) under concurrency, reports cache hit
rate from /metrics, and demonstrates batch-write reduction by firing a burst of
/search submissions and comparing request count vs DB batches.

Usage:
  python scripts/load_test.py                       # defaults
  python scripts/load_test.py --requests 5000 --concurrency 50
"""
import argparse
import json
import random
import statistics
import string
import time
import urllib.request
from concurrent.futures import ThreadPoolExecutor

BASE = "http://localhost:8090"


def get_json(path):
    with urllib.request.urlopen(BASE + path, timeout=10) as r:
        return json.loads(r.read())


def post_search(query):
    data = json.dumps({"query": query}).encode()
    req = urllib.request.Request(BASE + "/search", data=data,
                                 headers={"Content-Type": "application/json"}, method="POST")
    with urllib.request.urlopen(req, timeout=10) as r:
        return r.status


def timed_suggest(prefix):
    t0 = time.perf_counter()
    with urllib.request.urlopen(f"{BASE}/suggest?q={prefix}", timeout=10) as r:
        r.read()
    return (time.perf_counter() - t0) * 1000.0  # ms


def random_prefixes(n, prefixes):
    return [random.choice(prefixes) for _ in range(n)]


def pct(values, p):
    if not values:
        return 0.0
    values = sorted(values)
    k = int(round((p / 100.0) * (len(values) - 1)))
    return values[k]


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--requests", type=int, default=3000)
    ap.add_argument("--concurrency", type=int, default=40)
    ap.add_argument("--search-burst", type=int, default=2000)
    args = ap.parse_args()

    # A spread of prefixes; repeats let the cache warm up (realistic).
    letters = string.ascii_lowercase
    pool = [a + b for a in letters for b in letters][:300]

    print(f"== Suggestion latency: {args.requests} requests @ concurrency {args.concurrency} ==")
    before = get_json("/metrics")
    prefixes = random_prefixes(args.requests, pool)
    with ThreadPoolExecutor(max_workers=args.concurrency) as ex:
        latencies = list(ex.map(timed_suggest, prefixes))
    after = get_json("/metrics")

    print(f"  count   : {len(latencies)}")
    print(f"  mean    : {statistics.mean(latencies):.2f} ms")
    print(f"  p50     : {pct(latencies, 50):.2f} ms")
    print(f"  p95     : {pct(latencies, 95):.2f} ms")
    print(f"  p99     : {pct(latencies, 99):.2f} ms")
    print(f"  max     : {max(latencies):.2f} ms")

    hits = after["cacheHits"] - before["cacheHits"]
    misses = after["cacheMisses"] - before["cacheMisses"]
    total = hits + misses
    print(f"  cache   : {hits} hits / {total} ({(hits/total*100 if total else 0):.1f}% hit rate)")
    print(f"  db reads: {after['dbReads'] - before['dbReads']}")

    print(f"\n== Batch-write reduction: {args.search_burst} /search submissions ==")
    b0 = get_json("/metrics")
    burst_queries = random_prefixes(args.search_burst, pool)  # lots of repeats -> aggregation
    with ThreadPoolExecutor(max_workers=args.concurrency) as ex:
        list(ex.map(post_search, burst_queries))
    time.sleep(3)  # let the timer flush
    b1 = get_json("/metrics")

    reqs = b1["searchRequests"] - b0["searchRequests"]
    batches = b1["dbBatches"] - b0["dbBatches"]
    rows = b1["rowsWritten"] - b0["rowsWritten"]
    print(f"  search requests : {reqs}")
    print(f"  db batches      : {batches}")
    print(f"  rows written    : {rows}")
    if batches:
        print(f"  reduction       : {reqs} requests -> {batches} batched writes "
              f"({reqs/batches:.1f}x fewer write ops)")
    print("\nFull /metrics:", json.dumps(b1, indent=2))


if __name__ == "__main__":
    main()
