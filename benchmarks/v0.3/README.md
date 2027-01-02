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

## Policy and inference

Use the same Maven environment as above. Run CONTROL=true mvn -f backend/pom.xml test -Dtest=ControllerTest and python benchmarks/controller.py backend/target/control.ndjson. The artifact control.ndjson records 1,920 blocks of 64 queries. The historical v0.2 shadow trials 6111/6112 suggested exact retention for dashboards, Zipf and scans, LRU on bursts and rolling reads, and AI_NEIGHBOR on some capacity-constrained overlaps. These motivated heuristic bins, without a fitted threshold search. Seeds 821/822 shuffle ten families of six blocks each. The controller sees features of completed blocks only, never workload names. A 64-decision ring and four context bins bound selector state.

The rule requires two consecutive recommendations and waits two blocks after switching. Fallback overrides cooldown on high inference overhead or abrupt high loss. Bandit mode explores one random arm at eligible multiples of eight through block 128. It updates only the observed arm in the preceding context, with two samples and a 0.04 margin for alternatives. Loss divides estimated database work plus measured inference by the nominal charge for 64 independent 12-hour calls. Startup and hourly costs come from Planner.LOCAL. These costs are a proxy. All 122,880 synthetic requests must match, without dropping work. No per-arm warm shadow cache. Selection overhead includes session reconstruction but excludes correctness checks.

At 24 hours rule control made 5,041 calls vs 5,560 LRU and 4,845 EXACT. At 96 it made 3,368 vs 3,469 LRU and 3,268 FOREST. The bandit made 5,640 and 3,502. No adaptive default. The initial policy is LRU. Rule and bandit record decision events including terminal decisions, so the final proposed switch may have no follow-up demand.

For actual training and validation see ../../docs/MODEL_CARD.md. Candidate metadata and JDBC measurements are in candidate.json and validation.json. Keep the rejected candidate out of the service.

## Prefetch

PREFETCH=true BUDGET=true mvn -f backend/pom.xml test -Dtest=PrefetchTest,SpeculationTest,BudgetTest. Original traces landed at 240 vs 64 calls including speculative reads for rolling, 239 vs 298 for random fixed. New budget.ndjson has 36 trials, seeds 861/862, 96 queries each, nine families, one 48-hour LRU and COVER. A confidence score is the top positive stride frequency across up to 16 observations. Require five strides, at least 80% support and every fourth demand. Propose four adjacent hours. Reserve at most 20 one-call jobs and 80 hours. No waiting queue. Reject stale proposals, changed generations and busy pools before dispatch. Once submitted to JDBC, ordinary engine leases and driver timeouts apply. There is no preemption of already-running SQL.

All 3,456 demands matched. ROLL used 72 vs 192 calls at identical retrieved hours, including 40 speculative calls. VARIABLE issued 72 new hours of which 40 were wasted. RANDOM issued none. Evictions during speculation count displaced entries without proving that their absence harmed later demands. Timing includes the first per-signature reference in wall time, outside demand p95. Idle slots were enforced by awaiting the future. No interference or production latency claim.

## Local cluster

Build with mvn -f backend/pom.xml verify. If the base image is missing, docker build -t chronos-ai-app:latest . from root provides the JRE. Docker Compose reads the existing local .env. Use a dedicated chronos-research project with no prior instances. Do not send other clients to these ports.

```sh
docker compose -f compose.research.yaml up -d --wait
python benchmarks/cluster.py
python benchmarks/cluster.py --faults
python -m unittest discover benchmarks -p test_cluster.py
docker compose -f compose.research.yaml down
```

The wrapper mounts the verified JAR into four local JVMs. A NONE oracle plus 1/2/3 owners, no exposed database, only 127.0.0.1 ports 18090-18093. The failure command stops and restarts only disposable n1 and writes only fixture id 1 (original 4829). Run after the main study. Outputs in backend/target. The recorded trial used the pre-version-bump 0.2.0-named JAR with Phase II changes.

One serial coordinator, seeds 871/872 reverse treatment order. Each 60-query trace uses 12-hour reads with starts in [0,71] and skew to unfiltered demand. Signature and day keys use rendezvous hashing. Consecutive same-owner fragments merge, more than eight fragments fall back. Reported bytes measure response bodies only. Counts are acknowledged work and exclude reference traffic. Fault metrics include verification and rollback. Each request has a socket timeout. Tests cover stale versions, membership contraction, unavailable fallback and ambiguous writes. Real multi-container trials cover stop, restart, write while fenced, fresh rejoin and duplicate reset. They do not establish concurrent distributed consistency, a throughput gain or reliable recovery quantiles.

## SQL-only scale sensitivity

Run python benchmarks/large.py with Docker and the cached postgres:17.7-alpine image. Allow several GB disk space. The disposable network-disabled containers run sequentially with 384 MiB RAM, one CPU and a 180-second statement limit. No host mounts. Input follows database/001.sql. Temporary tables and EXPLAIN ANALYZE compare primary-only, time-indexed and additional compound-index layouts with alternating dense and sparse validation. The two runs took about 23 and 52 seconds after startup. Repeated answers agreed. The timing order is confounded by page residency. These sql-*.json files measure aggregate SQL, without the Java cache.

## Publishing

python benchmarks/phase2.py creates the compact public snapshot from this folder. Test locally with CHROME=chrome node frontend/replay.mjs. The controller display shows seed 821. P95 values are never merged into a pooled quantile. A small number of repeated trials limits precision.

## After the v0.3.0 tag

Keep these separate from the release controls. From main with the local fixture and DB_PASSWORD exported run the following.

```sh
INTERFERENCE=true mvn -f backend/pom.xml test -Dtest=InterferenceTest
python benchmarks/interference.py backend/target/interference.ndjson
PACING=true mvn -f backend/pom.xml test -Dtest=SpacingTest
python benchmarks/pacing.py backend/target/pacing.ndjson
```

### Overlapping foreground and speculative work

At a three-connection limit, six paired seeds (881 through 886) reverse the on/off order on alternating starts. Each trial serves 96 rolling demands at capacity 48 and drains futures only at the end. Per-request timing includes the decision and submission. Total physical calls include speculative work. Worker admission checks spare connections before dispatch. A foreground query may still race with a previously admitted read.

Without a pause the enabled policy averaged 95.33 total calls vs 96, but 112.33 hours vs 107. Paired mean call delta was -0.67, percentile interval [-3.67, 1.00]. With a requested 16 ms pause after each response it averaged 36.33 vs 96 calls, 107.33 vs 107 hours. Paired call delta was -59.67 [-60,-59]. Both mean p95 delta intervals included zero. Resample six paired seeds 5,000 times using seed 893. The interval is descriptive and cannot separate ordering, warmup or autocorrelation. One sequential reader plus one worker cannot establish fairness across independent tenants.

### Pacing sensitivity

One producer spins only until each scheduled dispatch, at most 28 ms across a wave of eight submitted tasks. This is a laboratory timing control that consumes CPU. The eight readers are prestarted and do not sleep. Six seeds 901 through 906 shuffle spacing and reverse mode order. Cold waves progress in ascending hour order with one-hour shifts. This differs from random registration after the original barrier. Measure observed interarrival gap as the span of actual worker starts divided by seven. Deadline latency includes dispatch lateness. Values below are means of six trials of 64 requests per mode.

| Target ms | Actual mean ms | Edge calls | Edge hours | Exact p95 ms | Edge p95 ms |
|---|---|---|---|---|---|
| 0 | 0.032 | 61.5 | 184 | 6.409 | 4.324 |
| 0.25 | 0.250 | 64 | 226.83 | 7.510 | 5.451 |
| 0.5 | 0.499 | 64 | 347.33 | 3.937 | 4.049 |
| 1 | 1.000 | 64 | 526.5 | 2.570 | 2.275 |
| 2 | 1.998 | 64 | 769 | 3.759 | 3.197 |
| 4 | 3.992 | 64 | 906.5 | 5.199 | 6.322 |

Exact took 64 calls and 1,024 hours throughout. Every nonzero paced condition retained all calls even with substantial hour savings. Ascending adjacent requests typically each need a new suffix. Random registration can instead enclose intervals. The measured clock improvement changes the interpretation of the initial nominal 1 ms study. No universal latency or call reduction follows.
