# CHRONOS AI: Investigating Learning-Augmented, Fragmentation-Aware Caching for Analytical Time-Range Queries

Independent engineering report · January 2027 · Phase II follow-up to release 0.2 · Not peer reviewed

## Abstract
Reusing more hours of a database result can increase the number of queries needed to fill its gaps. We isolate this effect in a bounded Java interval cache backed by PostgreSQL. Of 70 extra calls observed under the original learned policy, 64 were additional reads within requests that already needed SQL. A calibrated interval planner reduced the learned policy's calls from 698 to 651 on separate traces, tying a single covering read. Neighborhood-aware learning reduced calls against a matching deterministic policy at both evaluated capacities. It did not consistently outperform LRU or lower tail latency.

## 1. Introduction and motivation
An hourly dashboard advances six hours. Eighteen cached hours could satisfy most of the new 24-hour request. If those hours are scattered, four small SQL calls can cost more than one larger read. The system therefore has two decisions, which hours to keep and how to fetch what remains.

## 2. Problem formulation
A request is a validated signature and an aligned UTC half-open range. Minimize end-to-end service time subject to identical hourly records, bounded logical storage and managed invalidation. Hit rate, SQL calls, returned hours and estimated recomputation work are separate measurements. Neither SQL calls nor returned hours measures physical I/O.

## 3. Related work
The Netflix Druid case study [1] motivates factoring intervals out of cache identity and preserving known empty results. Learning Relaxed Belady [2] motivates predicting future utility for replacement. TinyLFU [3] motivates treating admission separately from replacement. CHRONOS uses its own bounded history and score comparisons. We claim neither equivalence to those implementations nor scientific novelty.

## 4. Architecture and interval caching
A Spring endpoint validates immutable queries and orders equality filters. A Java access-ordered map stores either exact results or hourly count, sum, minimum and maximum. SQL fills known gaps using bound values. A missing SQL group becomes a cacheable empty hour. Average divides sum by count. Valid cached positions survive redundant covering reads. No prediction changes the stored values. Entries expire after five minutes. A 384-byte logical header plus 96 bytes per hour determines capacity. Bounded metadata and transient allocations are separate.

## 5. Retrieval planning
Number the missing runs from one through k. D(0) = 0. D(j) is the minimum over i ≤ j of D(i−1) plus the predicted cost of spanning runs i through j. Optimal substructure follows by replacing any suboptimal prefix while retaining the last group. This proof assumes independent additive cost and ordered contiguous groups. Dynamic programming takes quadratic time and linear memory. For more than 64 gaps, an exact affine shortcut compares bridge length times marginal cost with a saved startup.

From 400 JDBC timings we estimated approximately 2.51 ms startup and 5.99 microseconds per hour using two median anchors. On the next 200 observations a separate positive linear model gave lower mean absolute error for sparse reads and higher error on dense reads. Over 100 deliberately fragmented requests per variant it made 130 calls versus 120 analytical. Cost errors, observed timings and trace geometry are published separately. No global query optimality is implied.

## 6. Learning and fragmentation-aware optimization
The original logistic model predicts reuse over eight requests using capped recency, prior frequency, window size and position. Retention utility is probability times estimated work per byte. A deterministic alternative uses a logarithmic frequency factor. Both age incumbent scores and search the 16 oldest residents. At capacity a challenger below the weakest candidate is bypassed. An adjacency multiplier of one plus the number of resident neighbors won on development seeds 901 and 902. Other tested coefficients were 0, 0.25 and 4. No held-out trace selected this parameter.

Separate experiments compared logistic, extended features, random forest, histogram boosting, LightGBM and future-count regression. Censor the final eight requests within each split. Validation forest F1 was 0.847 but dropped to 0.585 and 0.569 under synthetic shifts. Only the portable forest and original logistic serve retention predictions. Invalid artifacts fall back to deterministic scoring. A four-bin length monitor compares 500-request windows to the reference mix with Jensen–Shannon divergence. On 100 stationary synthetic blocks it alarmed once. A forced shift to 48 hours after request 300 was detected at the first boundary in all 100 trials. This is a severe artificial shift, not evidence for subtle drift detection.

## 7. Concurrency architecture
A bounded admission semaphore and fair generation lock allow 16 readers. Equivalent concurrent requests join a future. Only metadata work holds the engine monitor. Managed writes wait for all leased readers, then invalidate storage and history even on failure. Joined responses carry the leader trace. Entry expiration, failed loads, follower interruption and external writers have different semantics. In particular, external writes are unsupported. Overlapping requests with different endpoints can still duplicate work.

## 8. Experimental methodology
The reference machine was a Windows 11 laptop with an i5-12500H, 16 logical processors and 15.7 GiB RAM. Temurin 21 used PostgreSQL 17.7 Alpine through Docker Desktop. The main experiments used 10,000 deterministic rows with timestamp and region-time indexes. Each strategy received the same workload, budget and warmup within a study. Reverse order on the second seed reduces but does not eliminate runtime bias. Latency starts before engine invocation. HTTP is excluded. Unless specified, p95 is the average of nearest-rank trial percentiles. Timing comparisons are descriptive.

## 9. Results and ablations
The original run had 1,042 requests needing SQL under LRU and 1,048 under AI. Follow-up reads were 17 and 81. A single-worker replay reproduced the 64 extra follow-ups. Aggregate historical data cannot reconstruct individual evictions. A new tagged reproduction differed by two calls in the policy gap due to the concurrent workload.

| Planner on original AI | Calls | Redundant hours | Mean p95 ms |
|---|---:|---:|---:|
| Separate gaps | 750 | 0 | 3.052 |
| Original rule | 698 | 72 | 2.935 |
| Merge through two hours | 676 | 85 | 2.437 |
| Cover | 651 | 206 | 1.823 |
| Dynamic programming | 651 | 206 | 1.949 |

The following retention comparison fixes the planner. Each cell represents 1,200 demands across ten workload families and two new seeds.

| Policy | Calls at 24 hours | Calls at 96 hours |
|---|---:|---:|
| LRU | 877 | 587 |
| Cost | 983 | 581 |
| Logistic | 937 | 581 |
| Deterministic neighborhood | 928 | 581 |
| Learned neighborhood | 902 | 568 |
| Learned admission, LRU victim | 912 | 580 |
| Learned eviction, always admit | 936 | 588 |

The learned neighborhood variant improved on its matched heuristic but had higher p95 than LRU at both capacities. In the separate million-row experiment the forest made 140 calls versus LRU's 135, with mean p95 of 17.06 versus 23.24 ms. At 10,000 rows the latency order reversed. Temporary table buffering limits comparison to the scale study.

## 10. Failure analysis and discussion
At eight workers with zero residency, equivalent requests shared 210 of 720 executions. At two workers mean p95 increased from 3.66 to 7.57 ms. The test suite forces a failed leader, follower error propagation, retry, parallel reads and writer exclusion. No mismatches occurred in the recorded database studies.

On rolling windows, bounded speculation cut total SQL from 240 to 64. Fixed prefetch increased random calls from 239 to 298. The experiment assumes idle slots and includes speculative time in wall time. Six shadow policies in a separate simulator spent 2.601 seconds to save 0.931 modeled seconds at the smaller capacity. Neither mechanism runs automatically.

## 11. Limitations and threats to validity
Synthetic access patterns, two-seed trials, operating system scheduling, pooled connection reuse and warm database buffers limit generalization. Reference answers share SQL generation with the engine. The studies do not isolate all database costs. We did not measure production traffic, replication, external invalidation, byte-exact heap residency or statistical significance. More complex models can lose calibration under changes in workload.

## 12. Future work and conclusion
Repeat on independent traces and hardware, estimate query-level opportunity costs and test adaptive mechanisms under mixed arrival rates. Fewer gaps explain most of the historical SQL difference. For the evaluated data a covering read achieved the same call count as the dynamic planner. The learned policy's advantage depends on workload and capacity. Keep LRU as the conservative default.

## 13. Arrival sensitivity

The post-release engine shares exact requests by default. A research source first registers uncovered intervals under a short lock, then reads outside it and publishes its owned data before joining older reservations. An owner may borrow a prefix and a suffix. It keeps interior overlap intact to avoid turning one call into two. Holding the read generation through completion prevents managed writes from crossing active reservations.

The original synchronized study was rerun with the same seeds. All 3,840 requests matched. Eight workers reduced 320 calls to 93, compared with 133 previously. Both shared runs retrieved 1,240 hours. Interleaving changes interval ownership even when the final union is the same.

A second experiment varies launch patterns, occupancy and pressure in 328 trials with 32 attempts each. The four-connection pool serves up to 16 admitted requests. PostgreSQL slices matched 10,051 admitted responses. All 445 rejections occurred with 32 workers. Eight-worker results below sum two seeds and average trial p95. The stagger is requested spacing, subject to host oversleep.

| Workload | Exact calls | Edge calls | Exact p95 ms | Edge p95 ms |
|---|---|---|---|---|
| Synchronous |64|16|10.34|6.44|
| 1 ms stagger |64|48|11.85|7.48|
| Half primed |64|8|4.18|3.71|
| Warm |0|0|0.13|0.22|
| Disjoint |64|64|5.17|7.72|

At 20 ms spacing neither setup saved SQL. The nominal one-millisecond aggregation window gave nine synchronous calls with 20.05 ms p95. Per-hour coordination made 467 calls. Coalescing helps some overlapping misses, but delayed starts and heavy fragmentation can dominate the savings. No service change.

## 14. Policy and model selection

The experimental single-stream controller uses 64 completed requests, two confirmations and two cooldown blocks. It records workload overlap, repeats, lengths and cache outcomes. The contextual alternative explores at bounded periodic opportunities and updates only the chosen action. Each switch begins cold. The experimental objective combines measured read counts and hours with a fixed startup and marginal cost. No workload label reaches the selector. On 122,880 synthetic decisions across arms all returned rows matched. Values below exclude inference and selection overhead, which are recorded separately.

| Capacity | Best fixed, modeled seconds | LRU | Rule | Bandit |
|---|---|---|---|---|
|24|Exact 12.608|14.333|12.998|14.550|
|96|Forest 8.445|8.963|8.705|9.050|

A new logistic model trained on 1,200 PostgreSQL-backed query observations improved Brier loss from 0.1667 to 0.1294 on the next 600 requests, after horizon censoring. The validation replays used the same 600 demands on both models at both capacities. Calls fell from 473 to 469 at 24 hours and from 268 to 247 at 96. At 24 hours retrieved hours rose from 5,098 to 5,121. The independent two-percent work improvement requirement failed. The candidate was rejected. This is a development comparison without an independent final test set.

## 15. Idle-slot speculation

The original rolling result reproduced exactly, 240 to 64 calls counting both demand and speculation. Under the separately budgeted policy, two 96-demand rolling trials changed from 192 calls to 72, of which 40 were speculative. In each run both configurations retrieved 107 hours. Contiguous speculative batching accounts for the savings. Variable strides used 32 speculative hours and wasted 40. Both random arms made 191 calls. The worker is awaited between demands. No service-level interference benefit has been established.

## 16. Multi-container ownership and failure

A single local coordinator routes sequential queries to one, two or three Java caches sharing a disposable PostgreSQL database. A separate NONE endpoint provides direct reference reads and one bounded fallback. A write fences members before execution. Only fresh acknowledged engines rejoin. This protocol assumes one trusted writer and has no consensus or durability guarantees.

Across 1,800 routed queries all matched reference slices. At 96 total hours, signature routing used 95 calls with one owner and 114 with three. At 96 hours per node, three owners needed 72 calls. Extra memory changes the conclusion. A stopped owner required 2.07 seconds for fallback. Restart and successful rejoin took 12.96 seconds including application startup. A missed write, stale membership token and duplicate resets were checked. This is a local failure exercise with one sample.

## 17. Scale and limits

A separate SQL-only study ran in disposable one-CPU, 384 MiB PostgreSQL containers. Twelve plans per size reconciled across five and ten million rows. At ten million, sparse 12-hour requests took 1,144 to 1,161 ms without a time index, 95 to 100 ms with one, and 31 to 33 ms with an additional region-time index. The first dense indexed read took 6,682 ms versus 82 ms on repeat. Index build order, local buffering, repeated validation reads and startup effects confound latency. These are SQL observations, not engine throughput measurements.

Explore the [recorded laboratory](https://sushil2k4.github.io/Chronos-AI/lab.html) and [follow-up manifest](https://github.com/Sushil2k4/Chronos-AI/tree/main/benchmarks/v0.3). Each comparison uses short runs. No production readiness, generalization or novelty claim follows.

## References
1. [Netflix TechBlog, Stop Answering the Same Question Twice, 2026](https://netflixtechblog.com/stop-answering-the-same-question-twice-interval-aware-caching-for-druid-at-netflix-scale-22fadc9b840e)
2. [Song et al., Learning Relaxed Belady, NSDI 2020](https://www.usenix.org/conference/nsdi20/presentation/song)
3. [Einziger, Friedman and Manes, TinyLFU](https://arxiv.org/abs/1512.00727)

## Reproducibility appendix
Use the [repository](https://github.com/Sushil2k4/Chronos-AI), [historical manifest](https://github.com/Sushil2k4/Chronos-AI/blob/main/benchmarks/v0.1.0/manifest.md), [Phase II manifest](https://github.com/Sushil2k4/Chronos-AI/blob/main/benchmarks/v0.2/manifest.md) and [model card](https://github.com/Sushil2k4/Chronos-AI/blob/main/docs/MODEL_CARD.md). The artifacts include raw per-trial statistics and compressed per-request gap traces. The public replay shows recorded measurements and an interactive gap simulation.
