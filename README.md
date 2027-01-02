# CHRONOS AI
**Learning-Augmented Adaptive Database Caching Engine**

*Intelligence between the query and the database.*

**[Open the recorded research replay](https://sushil2k4.github.io/Chronos-AI/)** · [Technical report (PDF)](docs/REPORT.pdf) · [Study data](benchmarks/v0.2/manifest.md)

A dashboard moves its 24-hour window forward six hours. What does PostgreSQL need to recompute? For an unchanged query on a warm cache, CHRONOS reuses 18 hours and reads six. A second experiment asks whether learning future reuse helps when the cache fills.

![Actual local inspector showing 18 reused hours and six newly read hours](assets/inspector.png)

## Run locally
Docker Compose is sufficient. From a fresh checkout, generate a local password once. Keep the same password for the lifetime of the volume.

PowerShell

```powershell
if (!(Test-Path .env)) { Set-Content .env ("DB_PASSWORD=" + [guid]::NewGuid().ToString("N")) -Encoding ascii }
docker compose -f docker-compose.yml -f compose.app.yaml up -d --build --wait
```

Bash

```bash
test -e .env || (umask 077 && echo "DB_PASSWORD=$(openssl rand -hex 24)" > .env)
docker compose -f docker-compose.yml -f compose.app.yaml up -d --build --wait
```

Open [Cache laboratory](http://127.0.0.1:8090) once [health](http://127.0.0.1:8090/api/health) returns true. Press **Run query**, then **Shift +6h**. Switch to AI for learned retention, which starts a fresh cache. Inspect scores in Cache entries. Benchmark lab starts with recorded results. **Run trial** executes a separate cold cache for each selected policy. To stop without removing data use `docker compose -f docker-compose.yml -f compose.app.yaml down`.

PostgreSQL seeds 10,000 transactions on first initialization. For larger datasets set ROWS=100000 or ROWS=1000000 in .env before creating a new volume. To preserve an existing volume, stop that stack first and use a different Compose project name with `-p`. Host ports 55432 and 8090 bind to loopback. Keep this unauthenticated demo local and run only one app per database.

## How it works

```mermaid
flowchart LR
  UI[React lab or HTTP] --> Q[Validate and canonicalize]
  Q --> I[Hourly index]
  I -->|hits| M[Merge in UTC order]
  I -->|gaps| P[(PostgreSQL)]
  P --> M
  P --> A[Admission and eviction]
  A --> I
  T[Bounded access history] --> L[Java logistic model]
  L --> A
  W[Managed update] --> P
  W -->|invalidate| I
```

The public Java Engine accepts a Source and byte budget. PostgreSQL determines every aggregate. The model estimates reuse over the next eight requests. A missing or invalid model falls back to cost-aware ranking. [Design and complexity](docs/ARCHITECTURE.md) · [Research and references](docs/RESEARCH.md) · [Operating limits](docs/LIMITATIONS.md)

## Phase II findings

Of the 70 additional SQL calls made by AI in the original trial, 64 came from follow-up reads within requests already needing SQL. [See the gap traces and accounting](docs/FRAGMENTATION_ANALYSIS.md).

- On new planner trials the AI policy issued 698 calls under the original rule and 651 under dynamic programming. One simple covering read per miss also achieved 651.
- At 24 hours the learned neighborhood policy made 902 calls against LRU's 877. At 96 hours it made 568 against LRU's 587. Its mean p95 was higher at both capacities.
- The engine now supports concurrent reads and shares identical in-flight requests. In a zero-residency study at eight workers 210 of 720 requests joined a leader. Overlapping nonidentical requests can duplicate work.

Try **DP** and **AI_NEIGHBOR** locally. The default remains LRU with LEGACY planning. The inspector estimates alternatives against the same lookup. Choose FOREST for the experimental random forest. Benchmark lab compares the original five together or any one policy. The public site is a static replay, including an interactive simulation of a recorded lookup.

## Historical v0.1.0 results
Two trials per workload across ten workload families, 2,000 PostgreSQL-backed requests per policy, 10,000 transactions and a 23,040-byte logical budget. Zero response mismatches in this replay.

| Policy | Hours reused | SQL calls | Hours read | Mean trial p95 |
|---|---:|---:|---:|---:|
| Uncached | 0% | 2,000 | 27,600 | 3.58 ms |
| Exact LRU | 36.52% | 1,160 | 17,520 | 3.80 ms |
| Interval LRU | 57.03% | 1,059 | 11,860 | 2.93 ms |
| Cost-aware | 53.22% | 1,529 | 13,098 | 4.77 ms |
| CHRONOS AI | 57.86% | 1,129 | 11,682 | 2.93 ms |

**Interval LRU remains the default.** The learned policy reused more hours, yet fragmented reads required more calls. These local measurements do not establish a latency win. The logistic model achieved F1 0.714 and ROC AUC 0.679 on a shifted synthetic holdout. [Model card](docs/MODEL_CARD.md) · [Reproduction and simulation](docs/BENCHMARKS.md) · [Raw JSON](benchmarks/results)

## Query contract
Supply a half-open range within January 2026 aligned to UTC hours. Results are chronological, one per requested hour. COUNT counts transactions. SUM, MIN, MAX and AVG operate on cents. AVG uses sum and count rounded to six decimals. Empty hours return zero for COUNT and null otherwise. Optional equality filters are region, category, event and segment. See [allowed values](backend/src/main/java/ai/chronos/Query.java).

```bash
curl -X POST http://127.0.0.1:8090/api/query -H 'X-Chronos: 1' -H 'Content-Type: application/json' \
  -d '{"start":"2026-01-01T00:00:00Z","end":"2026-01-02T00:00:00Z","op":"AVG","filters":{"region":"east"}}'
```

```powershell
$body = @{ start='2026-01-01T00:00:00Z'; end='2026-01-02T00:00:00Z'; op='AVG'; filters=@{region='east'} } | ConvertTo-Json
Invoke-RestMethod http://127.0.0.1:8090/api/query -Method Post -Headers @{'X-Chronos'='1'} -ContentType application/json -Body $body
```

All POSTs require the header. [OpenAPI](http://127.0.0.1:8090/v3/api-docs) lists routes. GET /api/cache/stats reports active engine counters. POST /api/policies/select?policy=AI&hours=96 starts a fresh engine. POST /api/adjust?id=1&cents=500 changes the dataset and invalidates all entries. External writes are unsupported.

## Develop and test
- backend contains Java 21, Maven, Spring Boot, JDBC, JUnit and the portable model. database contains PostgreSQL initialization SQL.
- ml contains Python 3.12 training and tests. benchmarks contains both replay outputs and a summary script. The Java Bench and ReplayTest implement generation and timing.
- frontend contains React, TypeScript, Vite and Playwright. docs holds design decisions and experiment notes.

With the packaged app stopped and DB_PASSWORD exported from .env, run these Bash commands from the repository root.

```bash
set -a
. ./.env
set +a
docker compose up -d --wait db
PG_TEST=true mvn -f backend/pom.xml verify
python -m venv .venv
. .venv/bin/activate
python -m pip install -r ml/requirements.txt
python -m unittest discover ml
python ml/train.py
mvn -f backend/pom.xml spring-boot:run
```

In another terminal with Node 22, run `cd frontend && npm ci && npm run build && npx playwright install chromium && npm test`. Playwright starts Vite against port 8080. Use `npm run dev` for interactive development. For the packaged app set APP_URL=http://127.0.0.1:8090 before npm test.

For a standalone client run `python examples/query.py` against Docker. [Concurrent API semantics](docs/adr/003-concurrency.md) · [Planner assumptions](docs/adr/002-planning.md) · [Security](SECURITY.md). Research-only prefetch and adaptive experiments stay out of the live request path. [Contributing](CONTRIBUTING.md) · [MIT license](LICENSE)

## Phase II evidence and embedded integration
[Open the systems laboratory](https://sushil2k4.github.io/Chronos-AI/lab.html) ? [Reproduction package](benchmarks/v0.3/README.md) ? [Prior report](docs/v0.2/REPORT.pdf)

Exact sharing and LRU remain the service defaults. The new study includes 328 PostgreSQL arrival trials, six fixed retention baselines, an unpromoted challenger, budgeted prefetch, isolated cache owners and SQL measurements through ten million rows. Inspect the negative results before choosing a policy.

Build with Java 21 and Maven from the root. The independent [example](examples/Embedded.java) uses a custom report policy and local Source, without a server.

```sh
mvn -f backend/pom.xml verify dependency:build-classpath -Dmdep.outputFile=target/deps.txt
java -cp "backend/target/sdk/chronos-0.3.0-engine.jar:$(cat backend/target/deps.txt)" examples/Embedded.java
```

On Windows use a semicolon between the JAR and dependency classpath and read the latter with Get-Content -Raw. After mvn install use ai.chronos:chronos:0.3.0 with classifier engine in a local Maven project. The current POM still includes Spring dependencies. The classifier omits HTTP controllers, application configuration and static assets.
