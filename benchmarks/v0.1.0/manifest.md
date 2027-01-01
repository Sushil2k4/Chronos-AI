# Independent reproduction on 2027-01-02 IST
Tag v0.1.0 at 57dcd6a, Windows build 26300, i5-12500H with 16 threads, Temurin 21.0.13.1, Maven 3.9.11, Python 3.12.2, Docker PostgreSQL 17.7 Alpine. Seed table count 10000, sum cents 251045000, zero mismatches against deterministic amount formula. PK id, sales_ts and sales_region_time. reuse-1, 23040 logical bytes, TTL 300s. Seeds 123 and 456, ten workloads per seed and five policies. Ten disposable warmups, cold measured caches, one worker except four on OVERLAP. 100 PG and 5000 simulated requests per trial. Per-trial counters and timings are in the JSON files.

With DB_PASSWORD exported, database running, from an empty tag extraction run PG_TEST=true REPLAY=true mvn -f backend/pom.xml verify then python benchmarks/report.py. Copy benchmarks/results/*.json here. Original release files remain in ../results.

All eight tests passed. AI 1128 versus LRU 1060 calls, difference 68 versus published 70. Only the concurrent workload changed call counts. Thread scheduling is uncontrolled. Reuse and hours read matched for these two policies. Timings vary with runtime and machine state. No claim of identical latency.
