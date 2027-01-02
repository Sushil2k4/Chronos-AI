# Arrival study · recorded local PostgreSQL trials

Reproduced the prior 3,840-request synchronized trial on 9917435. All matched. At eight workers, physical calls went from 320 to 93 (historical 133) and hours from 7,680 to 1,240. Reproduction supports less database work, with scheduling-sensitive call counts.

## Controls

Trial code 0cedcb7 with original dataset and environment in ../v0.2/manifest.md. Run the following from root with DB_PASSWORD set, local Docker db healthy, JDK 21 and Maven 3.9. The profiled matrix took 43 s including Maven startup. Keep all concurrent writers outside the study stopped.

```sh
EDGE_STUDY=true mvn -f backend/pom.xml test -Dtest=OverlapTest,EdgeStudyTest
python benchmarks/edges.py backend/target/edges.ndjson
ARRIVALS=true mvn -f backend/pom.xml test -Dtest=ArrivalStudyTest -DargLine="-Xmx512m -XX:StartFlightRecording=filename=target/arrival.jfr,settings=profile,maxsize=64m"
python benchmarks/arrivals.py backend/target/arrivals.ndjson 8
jfr summary backend/target/arrival.jfr
jfr view hot-methods backend/target/arrival.jfr
SPACED=true ARRIVALS=true mvn -f backend/pom.xml test -Dtest=ArrivalStudyTest
```

Each of 328 cells attempts 32 queries in independent waves. Seeds 811/812 reverse mode order. Four pooled connections. One worker for cold and warm controls, 2/4/8/16/32 elsewhere. Zero capacity unless pressure (8 estimated buckets) or primed (128). Windows are 16 hours with one-hour shifts, except SAME and adjacent DISJOINT. Mixed alternates unfiltered and tech. Prime full union or half prefix outside timing. WRITE competes with a managed zero-row UPDATE exercising the real SQL and invalidation path without changing the demo rows. Value changes under reset are tested separately.

SYNC releases waves at a barrier. STAGGER requests one ms between launches, uniform uses [0,8) ms, Poisson uses exponential gaps averaging 0.8 ms, bursts separate groups of four by four ms. queue95 measures lateness against target, including barrier release. Mean trial p95 is wall time inside query including rejected attempts, excludes scheduling and verification. Rate counts verified results over wave wall time including checks. Counters sum worker time. gateNs counts exact follower and lease waits, waitNs covers source joins or aggregation, reserveNs times edge reservation, jdbcNs includes pool acquisition. acquireNs excludes priming, poolPeak samples concurrent connections on checkout including priming. Heap is sampled used JVM heap, not retained cache size. Redundant counts repeated signature-hours physically fetched per wave. Joins are events, not unique requests in bucket mode. Only reads enter calls. Hard failures abort. 10,051 results matched PostgreSQL reference slices, 445 overload rejections at 32 workers, zero observed follower timeouts.

## Eight workers, two seeds combined

| Scenario | Exact calls → edge | Exact hours → edge | Mean trial p95 ms |
|---|---|---|---|
| Sync |64 → 16|1024 → 184|10.34 → 6.44|
| Stagger |64 → 48|1024 → 319|11.85 → 7.48|
| Half primed |64 → 8|544 → 96|4.18 → 3.71|
| Warm |0 → 0|0 → 0|0.13 → 0.22|
| Disjoint |64 → 64|1024 → 1024|5.17 → 7.72|
| Same |8 → 8|128 → 128|2.09 → 2.86|

At eight workers, additional controls disable exact sharing, perform individual one-hour requests, or hold contiguous unions for nominal 1 ms or a 0.1/1 ms recent-join heuristic. Bucket mode produced 467 synchronous calls. Fixed windows reduced synchronous calls to nine but averaged 20.05 ms p95. Adaptive windows had 16 calls at 22.52 ms. OS oversleep can dwarf nominal deadlines. The flight recording counted 12,490 thread parks and 25 collections over the JVM lifetime. Only 147 execution samples, no reliable CPU hotspot attribution. JFR startup text caused a Surefire channel warning. All trials completed.

Requested spacing is not achieved spacing. Windows timer jitter reached 14.63 ms mean queue95 in the staggered exact arm. A separate 20 ms sensitivity run (spaced.ndjson) verified 256 more requests. Cold exact and edge each made 64 calls, 1024 versus 1009 hours. Half primed measured 96 versus 97 hours. Longer gaps removed almost all opportunities. Two trials per condition cannot establish significance. Use edge only for research on concurrent, partially redundant cold misses. No service promotion.
