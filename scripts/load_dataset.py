#!/usr/bin/env python3
"""
Load a search-query dataset (>=100k rows of query + count) into Postgres.

Default source: Wikipedia pageview dumps. Each hourly dump line is
    <domain> <page_title> <view_count> <bytes>
We keep English (`en`) article titles, turn them into search-like queries
(underscores -> spaces, lowercased, URL-decoded), aggregate view counts, and
keep the top N.

If the download is unavailable, pass --synthetic to generate a Zipf-distributed
dataset instead (still >=100k distinct queries).

Loading is done with `psql \\copy` so the only external requirement is the
PostgreSQL client (already installed); no Python packages are needed.

Examples
--------
  python scripts/load_dataset.py                 # download 1 hour, top 200k
  python scripts/load_dataset.py --hours 3 --top 300000
  python scripts/load_dataset.py --synthetic --top 150000
"""
import argparse
import csv
import gzip
import io
import os
import random
import subprocess
import sys
import urllib.request
from collections import defaultdict
from urllib.parse import unquote

PSQL = r"C:\Program Files\PostgreSQL\18\bin\psql.exe"
HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
DATA_DIR = os.path.join(ROOT, "data")
CSV_PATH = os.path.join(DATA_DIR, "queries.csv")
SCHEMA_PATH = os.path.join(ROOT, "src", "main", "resources", "schema.sql")

DB = dict(host="localhost", port="5432", db="typeahead", user="typeahead", password="typeahead")

PAGEVIEW_URL = "https://dumps.wikimedia.org/other/pageviews/{y}/{y}-{m:02d}/pageviews-{y}{m:02d}{d:02d}-{h:02d}0000.gz"


def looks_like_query(title: str) -> bool:
    if not title or len(title) < 2 or len(title) > 60:
        return False
    if ":" in title or title == "Main_Page" or title.startswith("List_of"):
        return False
    # mostly letters/digits/underscores
    cleaned = title.replace("_", "")
    return cleaned.isascii() and any(c.isalpha() for c in cleaned)


def download_pageviews(year, month, day, hours, top):
    counts = defaultdict(int)
    for h in range(hours):
        url = PAGEVIEW_URL.format(y=year, m=month, d=day, h=h)
        print(f"Downloading {url} ...", flush=True)
        try:
            with urllib.request.urlopen(url, timeout=120) as resp:
                raw = resp.read()
        except Exception as e:
            print(f"  ! failed: {e}", file=sys.stderr)
            continue
        with gzip.open(io.BytesIO(raw), "rt", encoding="utf-8", errors="ignore") as f:
            for line in f:
                parts = line.split(" ")
                if len(parts) < 3 or parts[0] != "en":
                    continue
                title = parts[1]
                if not looks_like_query(title):
                    continue
                try:
                    views = int(parts[2])
                except ValueError:
                    continue
                query = unquote(title).replace("_", " ").strip().lower()
                if query:
                    counts[query] += views
        print(f"  aggregated {len(counts):,} distinct queries so far", flush=True)

    if not counts:
        return None
    top_items = sorted(counts.items(), key=lambda kv: kv[1], reverse=True)[:top]
    return top_items


def generate_synthetic(top):
    print(f"Generating {top:,} synthetic queries (Zipf counts) ...", flush=True)
    nouns = ["iphone", "samsung", "laptop", "headphones", "camera", "shoes", "watch",
             "monitor", "keyboard", "mouse", "tablet", "charger", "speaker", "router",
             "python", "java", "react", "spring boot", "docker", "kubernetes", "redis",
             "postgres", "machine learning", "data science", "system design", "leetcode",
             "recipe", "weather", "news", "movie", "song", "game", "book", "course"]
    mods = ["", " pro", " max", " 15", " 14", " review", " price", " tutorial", " online",
            " near me", " 2024", " 2025", " best", " cheap", " deals", " vs", " setup",
            " guide", " for beginners", " download", " free", " specs", " comparison"]
    seen = {}
    rnd = random.Random(42)
    i = 0
    while len(seen) < top:
        q = (rnd.choice(nouns) + rnd.choice(mods)).strip()
        if i % 7 == 0:  # add variety so we reach `top` distinct entries
            q = f"{q} {rnd.choice(nouns)}"
        i += 1
        if q not in seen:
            rank = len(seen) + 1
            seen[q] = int(1_000_000 / rank) + rnd.randint(0, 50)  # Zipf-ish
    return sorted(seen.items(), key=lambda kv: kv[1], reverse=True)


def write_csv(items):
    os.makedirs(DATA_DIR, exist_ok=True)
    with open(CSV_PATH, "w", newline="", encoding="utf-8") as f:
        w = csv.writer(f)
        for query, count in items:
            w.writerow([query, count])
    print(f"Wrote {len(items):,} rows to {CSV_PATH}", flush=True)


def psql(sql=None, file=None):
    env = dict(os.environ, PGPASSWORD=DB["password"])
    cmd = [PSQL, "-h", DB["host"], "-p", DB["port"], "-U", DB["user"], "-d", DB["db"],
           "-v", "ON_ERROR_STOP=1", "-q"]
    if file:
        cmd += ["-f", file]
    else:
        cmd += ["-c", sql]
    subprocess.run(cmd, env=env, check=True)


def load_into_db():
    print("Ensuring schema ...", flush=True)
    psql(file=SCHEMA_PATH)
    print("Truncating + loading ...", flush=True)
    psql(sql="TRUNCATE queries;")
    copy = (f"\\copy queries(query,total_count) FROM '{CSV_PATH}' "
            f"WITH (FORMAT csv)")
    env = dict(os.environ, PGPASSWORD=DB["password"])
    subprocess.run([PSQL, "-h", DB["host"], "-p", DB["port"], "-U", DB["user"],
                    "-d", DB["db"], "-v", "ON_ERROR_STOP=1", "-q", "-c", copy],
                   env=env, check=True)
    psql(sql="SELECT count(*) AS rows FROM queries;")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--synthetic", action="store_true", help="generate data instead of downloading")
    ap.add_argument("--top", type=int, default=200_000, help="max rows to load")
    ap.add_argument("--hours", type=int, default=1, help="how many hourly dumps to aggregate")
    ap.add_argument("--year", type=int, default=2024)
    ap.add_argument("--month", type=int, default=1)
    ap.add_argument("--day", type=int, default=1)
    ap.add_argument("--skip-load", action="store_true", help="write CSV only, don't load")
    args = ap.parse_args()

    items = None
    if not args.synthetic:
        items = download_pageviews(args.year, args.month, args.day, args.hours, args.top)
        if not items:
            print("Download produced no data; falling back to synthetic.", file=sys.stderr)
    if not items:
        items = generate_synthetic(args.top)

    if len(items) < 100_000:
        print(f"WARNING: only {len(items):,} rows (<100k). "
              f"Increase --hours or --top, or use --synthetic.", file=sys.stderr)

    write_csv(items)
    if not args.skip_load:
        load_into_db()
    print("Done.")


if __name__ == "__main__":
    main()
