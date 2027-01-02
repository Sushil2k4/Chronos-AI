# Sharing in-flight interval edges

Post-release investigation at 98b4f85. The HTTP service still shares identical requests only. This experiment isolates the physical read boundary without changing the release, plans, retention or model.

## Design
One experimental Source per Engine, under its existing generation lease. Under a short monitor, borrow any matching pending prefix and suffix, then reserve the remaining contiguous span. Borrowed slices require equal complete identities, including operation and filters. Independent interior overlaps deliberately remain in the physical read to keep the upper bound of one SQL call per requested span. Only already registered owners can become dependencies. Every owner publishes its own immutable physical data before joining older futures, so dependencies cannot cycle. Exceptions propagate to dependents and remove the owner's reservation. Timeout or interruption abandons the follower only. Tests cover a contained read, two-sided bridge, filter isolation, failure, timeout, recovery and an interior span.

At most 16 spans are registered, each at most 744 hours. The simple scan uses O(F² + BF) worst-case work for F active flights and B hours including diagnostic overlap accounting. No network waits inside the registry monitor. Physical counts come from the wrapper when enabled. Engine stats count logical source invocations and cannot be interpreted as SQL counts under this wrapper.

## Reproduction
Same local 10,000-row PostgreSQL dataset and environment as [the historical replay](../v0.1.0/manifest.md). From root with DB_PASSWORD exported and the database running, run the following in Bash.

```bash
EDGE_STUDY=true mvn -f backend/pom.xml test -Dtest=OverlapTest,EdgeStudyTest
python benchmarks/edges.py backend/target/edges.ndjson
```

Recorded trials are [here](edges.ndjson). Frozen before evaluation. Seeds 705 and 706 reverse treatment order. Each trial runs 160 distinct-within-wave 24-hour requests through a barrier in waves of 2, 4 or 8 workers with a random start per wave. Neighbors start one hour apart or 25 hours apart. Capacity zero disables reuse across waves. Baseline leaders cannot coalesce because keys differ. Each variant follows one full-month reference read for the study, with no explicit warmup. P95 covers Engine.query wall time, throughput also includes barriers and correctness checks. Machine load was uncontrolled.

## Results
All 3,840 responses matched the reference. With one-hour shifts, calls for two seeds went from 320 to 320, 206 and 133 at 2, 4 and 8 workers respectively. The 8-worker treatment read 1,240 hours versus 7,680. That is the union of each wave. Disjoint reads remained at 320 calls and 7,680 hours for every concurrency level.

There is no reliable latency conclusion. Mean trial p95 rose from 58.58 to 94.89 ms at two workers with overlap. In the disjoint control with identical physical work it ranged from 19.51 to 110.87 ms across configurations. A wave synchronizes requests more tightly than most services. The result demonstrates reduced redundant work under those conditions. Before service integration, measure staggered arrivals, warm caches, contention, and failure rates with independent runs on an idle host.
