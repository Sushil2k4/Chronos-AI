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
