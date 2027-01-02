# CHRONOS AI: Investigating Learning-Augmented, Fragmentation-Aware Caching for Analytical Time-Range Queries

Independent engineering report · January 2027 · Research release 0.2 · Not peer reviewed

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

## References
1. [Netflix TechBlog, Stop Answering the Same Question Twice, 2026](https://netflixtechblog.com/stop-answering-the-same-question-twice-interval-aware-caching-for-druid-at-netflix-scale-22fadc9b840e)
2. [Song et al., Learning Relaxed Belady, NSDI 2020](https://www.usenix.org/conference/nsdi20/presentation/song)
3. [Einziger, Friedman and Manes, TinyLFU](https://arxiv.org/abs/1512.00727)

## Reproducibility appendix
Use the [repository](https://github.com/Sushil2k4/Chronos-AI), [historical manifest](https://github.com/Sushil2k4/Chronos-AI/blob/main/benchmarks/v0.1.0/manifest.md), [Phase II manifest](https://github.com/Sushil2k4/Chronos-AI/blob/main/benchmarks/v0.2/manifest.md) and [model card](https://github.com/Sushil2k4/Chronos-AI/blob/main/docs/MODEL_CARD.md). The artifacts include raw per-trial statistics and compressed per-request gap traces. The public replay shows recorded measurements and an interactive gap simulation.
