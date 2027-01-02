# reuse-1
Estimate repeat access to a signature-hour within the next eight requests. Only admission and eviction consume the estimate. No remote service. Synthetic traces of 4,000 requests per split use independent seeds 71, 207 and 991 in training, validation and test order. Each starts cold. Dashboard, sliding, random, burst and scan regimes rotate. The latter half of test switches to a different hot set and lengths.

Examples include the current observation. Prior count and last access exclude it. The ordered vector is log1p(request gap capped at 1000, also used for cold keys), log1p(prior count), log1p(window length), zero-based offset divided by length. Training standardizes using training-only mean and population deviation. Labels search the following H requests. Drop the last H requests independently in each split. Select H among 8, 16 and 32 by validation Brier skill relative to constant prevalence. Classification threshold 0.5 is used only for reporting. Admission compares utilities without a fitted cutoff.

On 66,785 shifted examples, logistic precision was 0.700, recall 0.730, F1 0.714, ROC AUC 0.679, average precision 0.756 and Brier 0.219. The histogram gradient boosting challenger reached average precision 0.782, F1 0.471 and Brier 0.302. It remains offline. Java uses the portable linear model for its small fixed inference path and lower Brier score. [Artifact and parity vectors](../backend/src/main/resources/reuse.json). See [engine measurements](BENCHMARKS.md).

History is bounded and can forget old keys. Synthetic traces have fewer distinct identities than a mixed real workload. Popularity drift, scans and filters can degrade calibration. Invalid schema, missing parameters or non-finite predictions use COST. Loading failures log once and fallback decisions are counted. Plausible but inaccurate coefficients may hurt performance. No online updates. Retrain with Python 3.12 and ml/requirements.txt using python ml/train.py, then rerun parity and replay before changing defaults.

## cost-1
Run python ml/cost.py. Fit separate positive linear regressions for unfiltered and exact sparse signatures using the first 400 timed JDBC reads. Test on the next 200. The input is span length in hours. No post-query counts are inputs. benchmarks/v0.2/cost.json reports ns errors and Python prediction time. Dense MAE was 1.77 ms versus analytical 1.30 ms. Sparse MAE was 1.27 ms versus analytical 1.40 ms, gradient boosting 1.07 ms. Deploy only the transparent affine challenger as opt-in LEARNED. Other signatures and failed loading use analytical cost. Slopes depend strongly on local row density and network startup.

BRIDGE=true mvn -f backend/pom.xml test -Dtest=BridgeTest writes target/bridge.ndjson under backend. Same environment as the planner study. Two single-hour misses surround 16,120,300,400 or 540 cached hours. Ten repetitions reversing order on odd trials. All 400 answers matched. Across 100 requests per mode, LEARNED made 130 calls versus DP 120. JDBC time summed to 371 versus 401 ms. Identical sparse work took 153 ms in COVER versus 101 in LEARNED, illustrating substantial timing noise. This does not justify a default change.

## forest-1 and offline challengers
Install ml/research.txt and run python ml/challengers.py with OMP_NUM_THREADS=2. Train on 2400 queries, seed 1701. Validation seed 1702 and two shifted test seeds 1703 and 1704 each have 1200 requests, with gradual then abrupt shifts in the test sets. Each split drops its final eight queries. Four original features are extended for selected models with past 8/32 request frequencies, adjacent recent demand and preceding four-query overlap. Future count is a regression target, never a probability. Results, training durations and batch inference times in benchmarks/v0.2/challengers.json. Listed sizes are serialized Python estimates. Simulation uses equal-size, equal-cost buckets, 16 oldest candidates, age decay and one covering read. It does not time a database. LightGBM, histogram boosting, extended logistic and future count remain offline. The forest validation F1 of .847 dropped to .585 and .569 under shift. The four-feature logistic achieved .755 and .767 on those shifts.

FOREST uses 16 shallow trees, float32 inputs matching sklearn traversal, exact leaf averaging and version, edge and parity checks at load. Invalid models fall back to COST. STUDY=forest runs the real Java comparison with DP, seeds 611,612, other controls per benchmarks/v0.2/manifest.md. All 7200 matched. Calls at 24 and 96 hours respectively were 910 and 578 versus LRU 879 and 606 and deployed reuse-1 951 and 581. Capacity matters. The forest is opt-in.

## Chronological local candidate, seed 841

The manual cycle uses an isolated Python worker limited to one numerical thread and a 120-second timeout. Run one registry writer per workspace. Activate the pinned Python environment. Set DB_PASSWORD and start the local PostgreSQL fixture.

```sh
LIFECYCLE=collect mvn -f backend/pom.xml test -Dtest=DemandTest,LifecycleTest
python ml/retrain.py
LIFECYCLE=validate mvn -f backend/pom.xml test -Dtest=LifecycleTest
python ml/lifecycle.py evaluate
python -m unittest discover ml
```

DemandLog records only sequence, signature digest, start and length, with a maximum 16,384 records. This study retains 1,800 validated queries. The first 1,200 train the standard four-feature logistic model and 600 validate. History resets at the split, horizon eight, censored suffixes in each partition. The trigger is manual. The candidate stays separate in backend/target. The registry checks artifact identity, schema, finite coefficients, predictive loss and both capacity comparisons. Require non-worse Brier, at least 2% less modeled work at both sizes and per-prediction nanoseconds at most 1.25 times baseline. Reject missing results or wrong request counts. Atomic catalog replacement retains one previous champion for python ml/lifecycle.py rollback after a promotion. Only the offline catalog changes. No runtime hot reload, remote trust mechanism or service replacement. Use a trusted workspace. JVM warmup favors the second evaluation and the measurements need replication.

Candidate Brier 0.12941 vs incumbent 0.16666 over 8,184 labeled examples. All 2,400 validation queries matched. Work fell 0.81% at 24 hours and 7.74% at 96. Rejected at the small capacity. Tests exercise rollback on controlled passing fixtures and reject incompatible, corrupted or degraded inputs. No live promotion occurred.
