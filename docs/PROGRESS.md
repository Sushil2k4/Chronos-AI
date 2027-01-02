# Engineering log
Phase 0 on main began with an empty origin and workspace. Windows 11 build 26300, 16 logical CPUs, 15.7 GiB RAM, Python 3.12, Node 26 and Docker Desktop. Local Maven and JDK under ignored .tools. Existing Sushil Git identity retained.
Roadmap and gates in order
1. Compare interval responses with PostgreSQL including concurrent writes.
2. Train chronological reuse model and prove Java parity and decisions.
3. Replay identical traces through all policies.
4. Inspect real engine in browser.
5. Verify quickstart, CI configuration, docs and tag.
Resume with git log -1 and git status, then follow AGENTS.md.
Phase 1 passed at 47d7c3a on main. Maven test with PG_TEST=true verified randomized parity (720 requests), expiry, memory, duplicate misses and invalidation. Grouped compatible requests after the first test trace failed to exercise partial hits. Next validate offline model and runtime parity.
Phase 2 on main at fa0b1a6. Python tests passed, horizon 8, test AUC 0.6791. Java parity and admission tests passed after adding repeated scan to exercise eviction. Next run REPLAY=true mvn -f backend/pom.xml test.
Phase 3 at 4e80cf0. Seven Java tests passed including both replay modes and 900 randomized comparisons. Zero mismatches. LRU saved more calls than AI. Next browser and packaging. Frontend dependency commit a12772f accidentally used numeric subject 350, preserved history.
Phase 4 on main f7a25b0 verified Chrome inspector, overlap, benchmark, mobile width and outage. Phase 5 HTTP tests and local Maven verify passed at 68c355a. Retraining left reuse.json unchanged. Next Docker quickstart, CI and release.
Phase 5 on main. Packaged browser test passed against port 8090. README and MIT license at 80f3d31. First hosted runner passed Maven, Python and Compose but Playwright 1.58 could not install Chromium on Ubuntu 26.04. Use Ubuntu 24.04 with Chrome matching local tests. Check Actions on main before release. Resume with git status and git log -1, follow README Docker setup and benchmarks/report.py. Future priorities are round-trip costs and concurrency. Release target v0.1.0.
Phase II A on main after f33b3e7. Archived release replay passed all eight tests, no mismatches. See benchmarks/v0.1.0/manifest.md. Next instrument raw gaps before planning.
Phase II B instrumentation pushed ec1d501. ProfileTest, TraceTest and EngineTest passed. 64 of 70 calls attributable to follow-up gap reads. See docs/FRAGMENTATION_ANALYSIS.md. Next compare planner alternatives.
Phase II B on main. Planner b520651 passed 1000 exhaustive comparisons and 1800 randomized queries. PostgreSQL planner study matched 12000 responses. DP tied COVER. Next compare neighborhood retention under identical planning.
Phase II C main after 5cf13cd. Frozen weight 1. PostgreSQL retention controls passed with 16800 matches. See benchmarks/v0.2/manifest.md. Next bounded concurrent readers and shared misses.
Phase II concurrent engine 4a1a603 on main. Failure, retry, overload, 16 simultaneous readers and invalidation passed. ParallelTest plus integration verify passed with 5760 matching responses. Next advanced models and lab.
Model studies on main at 6194c23, d4b9813 and cdb6780. Cost bridge 400, forest study 7200 matches. Drift calibration 1 of 100 stationary alarms, 100 detections at 200 post-switch requests. Advanced packaged lab passed both browser tests. Next static replay and technical report.

## Phase II research release 0.2 on main
All listed changes are pushed to origin/main. Preserve tag v0.1.0 at 57dcd6a. Use git log -1 and git ls-remote origin refs/heads/main to verify the current tip.

- 13b14c9 tested controlled speculation. Rolling helped on rolling traces and fixed prefetch hurt on random access. 85a2ea5 checked 2160 responses up to one million rows, all matched and the demo remained at 10k. 129501c found shadow costs can offset policy switching gains.
- 037f62a published the static replay at https://sushil2k4.github.io/Chronos-AI/ and 172838f added the four-page report. Chrome verified direct navigation, mobile, isolated sessions, refresh and missing data. The local application remains private. 60c769d added live planner and seed selection. dcfc3b8 expanded CI. a24ba0b includes the tested standalone Python example.
- c580c3e trimmed allocation sites. Two 510000-request replays matched. The GC count increased despite lower measured merge time. See benchmarks/v0.2/manifest.md. 5482295 independently tested edge timestamps, empty hours, aggregate precision and filtered SQL across all policies and planners. 0eb6ffe verified cancellation and failed-write invalidation.
- Latest local gate at 0eb6ffe passed 21 Java tests with 9 opt-in studies skipped. Four Python tests passed, npm ci, lint, build, two Chrome tests and the packaged Docker quickstart passed on the optimized application. See the Verify workflow on the release commit for hosted status.
- Resume from README Docker setup. Run python examples/query.py and CHROME=chrome node frontend/replay.mjs. With DB_PASSWORD and PG_TEST=true exported run mvn -f backend/pom.xml verify. Use REPLAY=true mvn -f backend/pom.xml test -Dtest=ReplayTest for the current engine. See benchmarks/v0.2/manifest.md for focused studies and docs/MODEL_CARD.md for training.
- Next investigate partially overlapping concurrent misses and coordinated cancellation of long database operations. Collect more representative workloads before choosing model promotion criteria. No hot retraining or automatic promotion, live prefetch or adaptive switching, multi-process invalidation, expanded SQL semantics or distributed deployment. Further work includes per-feature explanations and byte-accurate memory profiling. Keep alignment and scope constraints in AGENTS.md. No public database.

## After 0.2
Tag v0.2.0 and GitHub release verified at f08fc17. Verify 53251894522 passed. v0.1.0 unchanged. Post-release experiment 98b4f85 on main tested partial in-flight reuse without changing the deployed service. All 3840 PostgreSQL requests matched. See benchmarks/overlap/README.md and python benchmarks/edges.py benchmarks/overlap/edges.ndjson. Three additional deterministic concurrency tests passed. Timings on disjoint controls varied heavily. Next gate is staggered arrival and positive-capacity evaluation under controlled load before considering an opt-in service path.

## Phase II continuation on main
P0 at 14d57c2 and 0cedcb7 pushed. Reproduction and ten targeted tests passed. 328 trial matrix with 10051 matched and 445 busy at 32 workers. Follow-up 0f20985 had 256 matches. Keep exact default due to disjoint and timer controls. Reproduction in benchmarks/v0.3/README.md.
P1 experimental controller uses 64-observation blocks, cold switches, hysteresis and a bounded decision log. CONTROL=true mvn -f backend/pom.xml test -Dtest=ControllerTest then python benchmarks/controller.py backend/target/control.ndjson. Two tests passed. 122880 simulation responses matched. Neither adaptive variant beat the strongest fixed modeled work. Next evaluate candidate artifacts offline without changing service defaults.

## Research candidate 0.3.0 on main
P1 at 6c8b2ac and 7ac7252 pushed. Rule beat LRU on modeled work at both capacities. Exact and forest were stronger fixed baselines.
P2 at 6de8eb8 and 632259c pushed. Trained on a 1200-request prefix, validated on 600, 2400 JDBC replay matches. Gate rejected the candidate despite better Brier loss. See MODEL_CARD.md for commands. Retraining is manually triggered and separate from packaged inference.
P3 at 48d62b5 pushed. Original 240 vs 64 rolling calls reproduced. Budgeted comparison matched 3456 answers. First budget regression failed because admission advanced demand cadence. Split counters fixed it. Review found pre-start cancellation could strand the busy flag. 8f5818a separated execution and future completion. BUDGET=true PG_TEST=true mvn -f backend/pom.xml verify then passed 33 and skipped 13 with zero failures.
P4 at 1f987d3 and 13e90a6 pushed. 1800 serial routed responses matched. Stopped owner fallback and rejoin checked and disposable cluster removed. Three routing unit tests passed. Equal total capacity did not support a scale-out claim.
P5 at bf51606 pushed. Two bounded SQL containers verified 24 plans across 5M and 10M rows. Indexed first reads could be slower. No external workload validation.
P6 at c1bd76a pushed. Independent embedded Java example ran from the engine JAR. 10000 randomized session operations exercised version changes, selector exceptions and byte bounds. Seven Python ML tests passed. npm ci reported no vulnerabilities, lint and build passed. First browser test lacked a local API. LOCAL_JAR=true CHROME=chrome npm test now starts the packaged loopback API and passed both tests.
P7 at 6b745da and 38202b9 pushed. Hosted Verify 53293580034 and Pages passed. Local and public Chrome replay passed desktop, mobile, controls, reload and missing-data checks. Report update f683cbb preserves docs/v0.2. Version configuration fcb3cd8. Verify the final candidate SHA against origin/main and hosted Verify before publishing the concurrency research release.
Reproduction and trade-offs are recorded in benchmarks/v0.3/README.md and docs/MODEL_CARD.md. Next work per ROADMAP.md starts with better arrival precision, independent foreground interference trials and repeated runs. Keep LRU, exact sharing and the current model as service defaults. No public database. No new paid infrastructure.

## Verified release and post-release work
v0.3.0 published at 283d9d2 on main. Verify 53294002695 and Pages 53294001516 passed. Public Chrome replay passed on desktop and mobile. Public REPORT.pdf matched local bytes. Prior tags preserved.

Follow-up a1923bc verified 2,304 rolling responses with speculative futures joined only at trial end. No clear call advantage for immediate reads. b83e237 verified 4,608 more PostgreSQL responses with prestarted readers. PACING=true PG_TEST=true mvn -f backend/pom.xml verify passed 33 tests with 15 opt-in skips and zero failures. Every nonzero paced condition kept 64 SQL calls per trial, overturning any broad call-saving interpretation of the initial stagger. The requested and achieved means were both 1 ms in that cell. Reproduce using benchmarks/v0.3/README.md, post-tag section. These follow-ups are on main outside the release tag. Confirm current published status with git ls-remote origin refs/heads/main.

Next isolate registration order at fixed pacing and extend foreground interference tests to multiple independent readers and connection budgets. Maintain conservative defaults. No unattended retraining or remote workload collection.
