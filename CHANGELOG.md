# Changelog
## 0.2.0
- Preserve the initial release and archive its replay. Add per-request gap metrics, alternatives and calibrated interval planning.
- Add neighborhood retention, admission and eviction controls, forest inference, cost regression and drift diagnostics.
- Allow bounded parallel reads with shared identical requests and a managed writer barrier.
- Publish PostgreSQL studies, a recorded browser replay and a report. Prefetch and adaptive controllers remain experiments.
- ReplayTest now writes to backend/target/replay. Shared responses expose leader metrics. Count followers separately through /api/load.

## 0.1.0
First local research release. Includes managed PostgreSQL analytics, bounded hourly reuse, five policies, CPU training and inference, two replay modes and the browser laboratory. See docs/LIMITATIONS.md before use.
