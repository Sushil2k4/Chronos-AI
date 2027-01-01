# Explaining 70 additional reads
For successful tag queries let F count full hits and R count SQL executions beyond the first per request. The engine always issues at least one call on a miss, so calls = N − F + R. The archived LRU results show 958 full hits, 1042 non-full queries and 17 extra calls. AI has 952 full hits, 1048 non-full and 81 extra. Thus 6 + 64 = 70. Only the two-to-four gap path can issue extra calls. More than four gaps collapse to one request. This is a verified execution mechanism. The historical counters cannot identify individual eviction decisions.

## Controlled replay
Same snapshot and workload seeds as [the tag replay](../benchmarks/v0.1.0/manifest.md). One worker even for OVERLAP, cold per-policy starts and no disposable warmup. A full-range reference precedes each workload. Capture follows 30 discarded and 600 measured calibration calls. Every aggregate matched. Counts below are requests by number of raw missing runs.

| Policy | 0 | 1 | 2 | 3 | 4 | 5+ | Extra calls | Redundant hours |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| NONE |0|2000|0|0|0|0|0|0|
| EXACT |836|1164|0|0|0|0|0|0|
| LRU |957|1026|17|0|0|0|17|0|
| COST |849|878|132|74|32|35|376|187|
| AI |952|976|55|7|4|6|81|52|

The 64 excess follow-up reads recur. RANDOM and SHIFT each contribute 15, SPARSE and ZIPF 11 each. SCAN saves 35 first calls but adds 5 extra reads. HOT adds 27 first calls and 6 extra reads. This explains why overall hit ratios hide workload-specific effects. The one-call net difference from historical results is OVERLAP ordering.

For AI ZIPF seed 456, request index 68 starts at hour zero and misses [0,1), [2,3), [7,10), [11,12). Six missing hours need four SQL calls under the original rule. A covering read costs six redundant hours. Fragmentation is runs / missing hours (0 for a hit). A single one-hour miss also scores 1, so report raw counts alongside it. Database time includes JDBC and decoding. Inference overlaps lookup and merge.

Reproduce at ec1d501 with DB_PASSWORD exported and PROFILE_GAPS=true mvn -f backend/pom.xml test -Dtest=ProfileTest then python benchmarks/gaps.py. The harness streams [compressed traces](../benchmarks/v0.2/gaps.ndjson.gz) and [summary](../benchmarks/v0.2/summary.json). No request history accumulates in the live service.
