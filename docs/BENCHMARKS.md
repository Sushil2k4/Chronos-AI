# Research releases
[Study controls and outputs](../benchmarks/v0.2/manifest.md) · [Report](REPORT.md) · [Gap accounting](FRAGMENTATION_ANALYSIS.md) · [Tagged reproduction](../benchmarks/v0.1.0/manifest.md)

To reproduce historical numbers use the v0.1.0 tag. Current ReplayTest writes to backend/target/replay and uses the current concurrent engine. Sample live controls never rewrite release data. Rebuild the recorded demonstration with python benchmarks/export.py. Rebuild the PDF with Python Markdown 3.8.2 installed, npm ci in frontend, and CHROME=chrome node frontend/report.mjs from the root.

## Historical v0.1.0 measurements
### Does reuse save round trips?
Hypothesis: decomposing requests increases reuse, and a reuse model may protect hot buckets during scans. The measured strongest baseline was interval LRU for SQL calls. AI retrieved 178 fewer hours but issued 70 more SQL calls. Isolated gaps can require several calls even when hit rates rise. The difference in mean trial p95 is too small to infer a speedup. In simulation even retrieved hours increased against LRU despite higher reuse because covering reads include cached hours. Keep LRU as default.

Windows build 26300, i5-12500H, 16 logical processors, 15.7 GiB, Temurin 21.0.13.1, Spring Boot 3.5.12, Docker Desktop PostgreSQL 17.7 Alpine, 10,000 rows. Model reuse-1. Each policy starts empty at 23,040 estimated bytes after ten disposable warmup requests. Seeds 123 and 456 reverse policy order on second trial. Each runs dashboard, sliding windows, truncated Zipf, random, disruptive scans, bursts, changing hot sets, abrupt shift, sparse filters and concurrent overlap. One worker except four for overlap where scheduling varies. Same generated inputs across policies. Each trial uses 100 database or 5000 synthetic requests. Compare all aggregate records to slices of a complete reference read. The simulation uses synthetic counts and Java engine time only.

Reports sum counters, weight hit rates by requests or hours and average nearest-rank trial p95. Calls and retrieved hours are logical work, not physical scans. Timing includes monitor waits through Engine.query, excludes HTTP and comparison. Throughput includes verification and pool startup. Inference includes feature bookkeeping. Timings are machine-specific with no isolation or significance test. COST removes learned scoring, LRU removes ranking too. Neither isolates individual model features. No CPU profiler or physical I/O counters. Reproduce from root on fresh data with DB_PASSWORD, PG_TEST=true and REPLAY=true exported, then run `mvn -f backend/pom.xml test` and `python benchmarks/report.py`. See [raw runs](../benchmarks/results).
### postgres

| Policy | Full % | Partial % | Bucket % | Calls | Retrieved | Mean p95 ms | Predict ns/bucket |
|---|---:|---:|---:|---:|---:|---:|---:|
| NONE | 0.00 | 0.00 | 0.00 | 2000 | 27600 | 3.5763 | 0 |
| EXACT | 42.00 | 0.00 | 36.52 | 1160 | 17520 | 3.7998 | 0 |
| LRU | 47.90 | 23.40 | 57.03 | 1059 | 11860 | 2.9271 | 0 |
| COST | 42.35 | 29.25 | 53.22 | 1529 | 13098 | 4.7654 | 0 |
| AI | 47.60 | 26.95 | 57.86 | 1129 | 11682 | 2.9301 | 430 |

### simulation

| Policy | Full % | Partial % | Bucket % | Calls | Retrieved | Mean p95 ms | Predict ns/bucket |
|---|---:|---:|---:|---:|---:|---:|---:|
| NONE | 0.00 | 0.00 | 0.00 | 100000 | 1380000 | 0.0067 | 0 |
| EXACT | 43.63 | 0.00 | 37.94 | 56369 | 856428 | 0.0057 | 0 |
| LRU | 49.11 | 22.79 | 57.87 | 51684 | 581342 | 0.0209 | 0 |
| COST | 36.94 | 40.39 | 55.22 | 81534 | 618782 | 0.0275 | 0 |
| AI | 44.94 | 31.58 | 57.98 | 60515 | 583507 | 0.0319 | 318 |

## Post-release studies
[Phase II continuation](../benchmarks/v0.3/README.md) includes arrivals, policy switching, lifecycle comparisons, prefetch, multi-container and large SQL trials. [Interactive recorded results](https://sushil2k4.github.io/Chronos-AI/lab.html) and [archived prior report](v0.2/REPORT.pdf).

## Follow-up on main
[Precise pacing and nonblocking speculation](../benchmarks/v0.3/README.md#after-the-v030-tag) extend the archived release. At 1 ms achieved mean spacing both exact and edge made 64 calls per trial. Edge reduced retrieved hours from 1,024 to 526.5. The earlier barrier results are not representative of steadily ascending arrivals.
