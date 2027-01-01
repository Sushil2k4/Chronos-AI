import React, { useState, useEffect } from "react";
import { createRoot } from "react-dom/client";
import recorded from "../../benchmarks/results/postgres.json";
import "./style.css";

type Stats = (typeof recorded)[number]["stats"];
type Diagnostics = {
  model: string;
  planner: string;
  load: {
    active: number;
    shared: number;
    flights: number;
    errors: number;
    overloaded: number;
    waitNs: number;
    timeouts: number;
  };
  drift: {
    progress: number;
    windows: number;
    divergence: number | null;
    threshold: number | null;
    alarm: boolean;
  };
  decisions: {
    action: string;
    incoming: { hour: number };
    probability: number | null;
    utility: number;
    multiplier: number;
    threshold: number;
    victim: { hour: number };
  }[];
};
type Answer = {
  values: (number | null)[];
  trace: {
    shared: boolean;
    planningNs: number;
    plan: { mode: string; estimatesNs: Record<string, number> };
    metrics: {
      missing: number;
      gaps: { from: number; to: number }[];
      fragmentation: number;
      calls: number;
      redundant: number;
      dbNs: number;
      mergeNs: number;
      totalNs: number;
    };
    identity: string;
    hash: string;
    first: number;
    states: string[];
    fetched: { from: number; to: number }[];
  };
};
type Entry = {
  key: { signature: string; hour: number; length: number };
  entry: {
    hits: number;
    probability: number | null;
    cost: number;
    utility: number;
    last: number;
  };
};
type Model = {
  version: string;
  horizon: number;
  features: string[];
  weights: number[];
  test: { auc: number; f1: number; brier: number };
};
const pct = (a: number, b: number) =>
  b ? ((100 * a) / b).toFixed(1) + "%" : "—";
const hour = (i: number) => new Date(Date.UTC(2026, 0, 1, i)).toISOString();
const stamp = (i: number) => hour(i).slice(5, 13).replace("T", " ") + ":00";
const original = ["NONE", "EXACT", "LRU", "COST", "AI"];
const policies = [
  ...original,
  "NEIGHBOR",
  "AI_NEIGHBOR",
  "AI_ADMIT",
  "AI_EVICT",
  "FOREST",
];
const modes = [
  "LEGACY",
  "INDIVIDUAL",
  "NEAR",
  "COVER",
  "FULL",
  "DP",
  "LEARNED",
];
const ms = (n: number) => (n / 1e6).toFixed(3) + " ms";
const tabs = [
  "Query inspector",
  "Cache entries",
  "Benchmark lab",
  "Model & design",
];
async function api(path: string, post?: object) {
  const r = await fetch(
    "/api/" + path,
    post
      ? {
          method: "POST",
          headers: { "Content-Type": "application/json", "X-Chronos": "1" },
          body: JSON.stringify(post),
        }
      : {},
  );
  if (!r.ok)
    throw Error(
      "Request failed (" +
        r.status +
        "). Check input limits and engine availability.",
    );
  return r.status === 204 ? null : JSON.parse((await r.text()) || "null");
}
function Select({
  label,
  value,
  options,
  change,
}: {
  label: string;
  value: string;
  options: string[];
  change: (x: string) => void;
}) {
  return (
    <label>
      {label}
      <select value={value} onChange={(e) => change(e.target.value)}>
        {options.map((x) => (
          <option key={x}>{x}</option>
        ))}
      </select>
    </label>
  );
}
function App() {
  const [diag, observe] = useState<Diagnostics>();
  const [tab, setTab] = useState(0),
    [s, stats] = useState<Stats>(),
    [entries, list] = useState<Entry[]>([]),
    [model, info] = useState<Model>(),
    [answer, result] = useState<Answer>(),
    [error, fail] = useState(""),
    [busy, wait] = useState(false);
  const [start, from] = useState(0),
    [length, size] = useState(24),
    [op, operation] = useState("SUM"),
    [region, filter] = useState("All"),
    [unit, setUnit] = useState("");
  const [seed, setSeed] = useState(123),
    [strategy, setStrategy] = useState("DP");
  const [workloads, options] = useState<string[]>([]),
    [work, choose] = useState("ROLLING"),
    [sim, mode] = useState("PostgreSQL"),
    [runs, save] = useState<typeof recorded>(),
    [policy, select] = useState("All"),
    [requests, count] = useState(100),
    [hours, capacity] = useState(48),
    [workers, threads] = useState(1);
  async function refresh() {
    const [a, b, c, d, e] = await Promise.all(
      [
        "cache/stats",
        "cache/entries",
        "model/info",
        "workloads",
        "diagnostics",
      ].map((x) => api(x)),
    );
    stats(a);
    list(b);
    info(c);
    options(d);
    observe(e);
  }
  async function run(fn: () => Promise<void>) {
    wait(true);
    fail("");
    try {
      await fn();
      await refresh();
    } catch (e) {
      fail(String(e));
      stats(undefined);
      observe(undefined);
      list([]);
      info(undefined);
    } finally {
      wait(false);
    }
  }
  useEffect(() => {
    void run(async () => {});
  }, []);
  function configure(policy: string, planner: string) {
    void run(async () => {
      await api("policies/select?policy=" + policy + "&planner=" + planner, {});
      result(undefined);
    });
  }
  function query(i: number) {
    from(i);
    result(undefined);
    void run(async () => {
      result(
        await api("query", {
          start: hour(i),
          end: hour(i + length),
          op,
          filters: region === "All" ? {} : { region },
        }),
      );
      setUnit(op === "COUNT" ? "COUNT" : op + " · cents");
    });
  }
  const trace = answer?.trace,
    values = answer?.values || [],
    max = Math.max(1, ...values.map((x) => x ?? 0));
  const rows =
    runs ??
    recorded.filter((r) => r.config.workload === work && r.config.seed === 123);
  return (
    <>
      <header>
        <div>
          <svg width="32" height="32" viewBox="0 0 32 32" aria-hidden="true">
            <path
              fill="none"
              stroke="currentColor"
              strokeWidth="3"
              d="M3 4H28L5 28H29M5 9l6 6m10 2 6 6"
            />
          </svg>
          <strong>
            CHRONOS <em>AI</em>
          </strong>
          <span>Cache laboratory</span>
          <small className="right">
            {busy ? "Working…" : s ? "● Connected" : "○ Offline"}
          </small>
        </div>
      </header>
      <main>
        <nav>
          {tabs.map((t, i) => (
            <button key={t} aria-pressed={i === tab} onClick={() => setTab(i)}>
              {t}
            </button>
          ))}
        </nav>
        {error && (
          <p role="alert">
            {error}{" "}
            <button onClick={() => run(async () => {})}>Reconnect</button>
          </p>
        )}
        <section className="metrics">
          {[
            ["Policy", s?.policy],
            ["Leader requests", s?.requests],
            ["Full hits", s && pct(s.full, s.requests)],
            ["Partial hits", s && pct(s.partial, s.requests)],
            ["SQL calls", s?.calls],
            [
              "Mean engine",
              s?.requests
                ? (s.totalNs / s.requests / 1e6).toFixed(2) + " ms"
                : "—",
            ],
            ["Cache used", s && pct(s.used, s.capacity)],
          ].map(([k, v]) => (
            <div key={k}>
              <small>{k}</small>
              <b>{v ?? "—"}</b>
            </div>
          ))}
        </section>
        <fieldset disabled={busy}>
          {tab === 0 && (
            <>
              <div className="title">
                <h1>Query inspector</h1>
                <div className="right">
                  <button
                    disabled={start + length + 6 > 744}
                    onClick={() => query(start + 6)}
                  >
                    Shift +6h ↗
                  </button>{" "}
                  <button
                    className="primary"
                    disabled={start + length > 744}
                    onClick={() => query(start)}
                  >
                    ▶ Run query
                  </button>
                </div>
              </div>
              <section className="controls">
                <Select
                  label="Aggregate"
                  value={op}
                  options={["SUM", "AVG", "COUNT", "MIN", "MAX"]}
                  change={operation}
                />
                <Select
                  label="Region"
                  value={region}
                  options={["All", "east", "west", "north", "south"]}
                  change={filter}
                />
                <label>
                  January 2026 · UTC
                  <input
                    type="datetime-local"
                    step={3600}
                    min={hour(0).slice(0, 16)}
                    max={hour(743).slice(0, 16)}
                    value={hour(start).slice(0, 16)}
                    onChange={(e) => {
                      const i =
                        (Date.parse(e.target.value + "Z") -
                          Date.parse(hour(0))) /
                        3600000;
                      if (Number.isInteger(i) && i >= 0 && i < 744) from(i);
                    }}
                  />
                </label>
                <Select
                  label="Window (hours)"
                  options={["6", "12", "24", "48", "72", "168"]}
                  value={String(length)}
                  change={(v) => size(+v)}
                />
                <Select
                  label="Policy · resets cache"
                  options={policies}
                  value={s?.policy || "LRU"}
                  change={(v) => configure(v, diag?.planner ?? "LEGACY")}
                />
                <Select
                  label="Planner · resets cache"
                  options={modes}
                  value={diag?.planner ?? "LEGACY"}
                  change={(v) => configure(s?.policy ?? "LRU", v)}
                />
              </section>
              {trace ? (
                <>
                  <section>
                    <div className="title">
                      <h2>Interval coverage</h2>
                      <small className="right">
                        <em>● Reused</em>　<i>● Miss</i>　
                        <span className="expired">● Expired</span>　━ Fetched
                      </small>
                    </div>
                    <div className="strip">
                      {trace.states.map((state, i) => (
                        <div
                          key={i}
                          className={state}
                          title={stamp(trace.first + i) + " " + state}
                          style={{
                            borderBottom: trace.fetched.some(
                              (g) =>
                                trace.first + i >= g.from &&
                                trace.first + i < g.to,
                            )
                              ? "3px solid white"
                              : "none",
                          }}
                        />
                      ))}
                    </div>
                    <div className="title">
                      <code>{stamp(trace.first)}</code>
                      <small className="right">
                        {trace.states.filter((x) => x === "hit").length} /{" "}
                        {values.length} reused　 ·　{" "}
                        {stamp(trace.first + values.length)} UTC
                      </small>
                    </div>
                  </section>
                  <section>
                    <div className="title">
                      <h2>
                        {trace.plan.mode} ·{" "}
                        {trace.shared ? "Shared response" : "Execution plan"}
                      </h2>
                      <small className="right">
                        {trace.metrics.calls} SQL · {trace.metrics.redundant}{" "}
                        redundant hours · {trace.metrics.gaps.length} gaps
                      </small>
                    </div>
                    <p>
                      Planning {ms(trace.planningNs)}　 JDBC{" "}
                      {ms(trace.metrics.dbNs)}　 Merge{" "}
                      {ms(trace.metrics.mergeNs)}　 Total{" "}
                      {ms(trace.metrics.totalNs)}
                    </p>
                    <small>
                      Estimated retrieval time for this lookup · alternatives
                      were not executed
                    </small>
                    <div className="costs">
                      {Object.entries(trace.plan.estimatesNs)
                        .sort((a, b) => a[1] - b[1])
                        .map(([m, v]) => (
                          <div key={m}>
                            <small>{m}</small>
                            <code>{ms(v)}</code>
                            <meter
                              aria-label={m}
                              min="0"
                              max={Math.max(
                                1,
                                ...Object.values(trace.plan.estimatesNs),
                              )}
                              value={v}
                            />
                          </div>
                        ))}
                    </div>
                  </section>
                  <div className="grid">
                    <section>
                      <h2>
                        Hourly results <small>{unit}</small>
                      </h2>
                      <div className="bars">
                        {values.map((v, i) => (
                          <div
                            key={i}
                            title={
                              stamp(trace.first + i) + " · " + (v ?? "Empty")
                            }
                            style={{ height: ((v ?? 0) * 100) / max + "%" }}
                          />
                        ))}
                      </div>
                      <div className="title">
                        <small>0</small>
                        <small className="right">
                          Peak　
                          {Math.max(
                            ...values.map((x) => x ?? 0),
                          ).toLocaleString()}
                        </small>
                      </div>
                    </section>
                    <section>
                      <h2>Execution trace</h2>
                      <small>Canonical signature</small>
                      <code>{trace.identity}</code>
                      <small>SHA-256</small>
                      <code>{trace.hash}</code>
                      <small>PostgreSQL reads · UTC</small>
                      <code>
                        {trace.fetched
                          .map((g) => stamp(g.from) + " → " + stamp(g.to))
                          .join(", ") || "None · full hit"}
                      </code>
                    </section>
                  </div>
                  <details>
                    <summary>Result table · {unit}</summary>
                    {values.map((v, i) => (
                      <code key={i}>
                        {stamp(trace.first + i)}　{v ?? "null"}
                      </code>
                    ))}
                  </details>
                </>
              ) : (
                <section>
                  <h2>Inspect a rolling window</h2>Run a query, then shift six
                  hours to see which results the engine can reuse.
                </section>
              )}
            </>
          )}
          {tab === 1 && (
            <section>
              <div className="title">
                <h1>Cache entries</h1>
                <button
                  className="right"
                  onClick={() =>
                    run(async () => {
                      await api("cache/reset", {});
                      result(undefined);
                    })
                  }
                >
                  Clear cache
                </button>
              </div>
              <p>
                {s?.used} / {s?.capacity} estimated bytes · {s?.evictions}{" "}
                evictions · {s?.rejected} bypasses · oldest first, up to 256
                entries
              </p>
              <details>
                <summary>
                  Admission and eviction · {diag?.model} · last 64 pressure
                  decisions
                </summary>
                {diag?.decisions.length ? (
                  <table>
                    <thead>
                      <tr>
                        {[
                          "Incoming UTC",
                          "P(reuse)",
                          "Base",
                          "Neighbor ×",
                          "Candidate",
                          "Threshold",
                          "Decision",
                        ].map((h) => (
                          <th key={h}>{h}</th>
                        ))}
                      </tr>
                    </thead>
                    <tbody>
                      {[...diag.decisions].reverse().map((d, i) => (
                        <tr key={i}>
                          <td>{stamp(d.incoming.hour)}</td>
                          <td>{d.probability?.toFixed(3) ?? "—"}</td>
                          <td>{d.utility.toFixed(4)}</td>
                          <td>{d.multiplier}</td>
                          <td>{stamp(d.victim.hour)}</td>
                          <td>{d.threshold.toFixed(4)}</td>
                          <td>{d.action}</td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                ) : (
                  "No ranked decisions yet. Run a 168-hour query under AI."
                )}
              </details>
              <table>
                <thead>
                  <tr>
                    {[
                      "Signature",
                      "UTC start",
                      "Hours",
                      "Hits",
                      "P(reuse)",
                      "Cost",
                      "Utility",
                    ].map((x) => (
                      <th key={x}>{x}</th>
                    ))}
                  </tr>
                </thead>
                <tbody>
                  {entries.map(({ key: k, entry: e }, i) => (
                    <tr key={i}>
                      <td>{k.signature}</td>
                      <td>{stamp(k.hour)}</td>
                      <td>{k.length}</td>
                      <td>{e.hits}</td>
                      <td>{e.probability?.toFixed(3) ?? "—"}</td>
                      <td>{e.cost}</td>
                      <td>{e.utility.toFixed(4)}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
              {!entries.length && "No cached entries."}
            </section>
          )}
          {tab === 2 && (
            <>
              <h1>Benchmark lab</h1>
              <section className="controls">
                <Select
                  label="Workload"
                  options={workloads}
                  value={work}
                  change={(x) => {
                    choose(x);
                    save(undefined);
                  }}
                />
                <Select
                  label="Source"
                  options={["PostgreSQL", "Simulation"]}
                  value={sim}
                  change={mode}
                />
                <Select
                  label="Compare · All = original five"
                  options={["All", ...policies]}
                  value={policy}
                  change={select}
                />
                <Select
                  label="Requests"
                  options={["25", "50", "100", "150"]}
                  value={String(requests)}
                  change={(v) => count(+v)}
                />
                <Select
                  label="Capacity · hours"
                  options={["24", "48", "96", "192"]}
                  value={String(hours)}
                  change={(v) => capacity(+v)}
                />
                <Select
                  label="Planner"
                  options={modes}
                  value={strategy}
                  change={setStrategy}
                />
                <label>
                  Seed
                  <input
                    type="number"
                    min="0"
                    max="2147483647"
                    value={seed}
                    onChange={(e) =>
                      setSeed(
                        Math.min(
                          2147483647,
                          Math.max(0, Math.floor(+e.target.value)),
                        ),
                      )
                    }
                  />
                </label>
                <Select
                  label="Workers"
                  options={["1", "2", "4"]}
                  value={String(workers)}
                  change={(v) => threads(+v)}
                />
                <button
                  className="primary"
                  onClick={() =>
                    run(async () =>
                      save(
                        await api(
                          "benchmarks/run?policies=" +
                            (policy === "All" ? original.join(",") : policy),
                          {
                            workload: work,
                            requests,
                            hours,
                            workers,
                            seed,
                            planner: strategy,
                            simulation: sim === "Simulation",
                          },
                        ),
                      ),
                    )
                  }
                >
                  Run trial
                </button>
              </section>
              <section>
                <h2>
                  {runs ? "Live trial" : "Recorded PostgreSQL trial"} · {work}
                </h2>
                <code>{JSON.stringify(rows[0]?.config)}</code>
                <table>
                  <thead>
                    <tr>
                      {[
                        "Policy",
                        "Hours reused",
                        "Calls",
                        "Hours read",
                        "p95 ms",
                        "Req/s",
                        "Errors",
                      ].map((x) => (
                        <th key={x}>{x}</th>
                      ))}
                    </tr>
                  </thead>
                  <tbody>
                    {rows.map((r) => (
                      <tr key={r.stats.policy}>
                        <td>{r.stats.policy}</td>
                        <td
                          style={{
                            background:
                              "linear-gradient(to right,#17464b " +
                              pct(r.stats.reused, r.stats.requested) +
                              ",transparent 0)",
                          }}
                        >
                          {pct(r.stats.reused, r.stats.requested)}
                        </td>
                        <td>{r.stats.calls}</td>
                        <td>{r.stats.retrieved}</td>
                        <td>{r.p95Ms.toFixed(3)}</td>
                        <td>{Math.round(r.perSecond)}</td>
                        <td>{r.mismatches}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
                <p>
                  Across both recorded seeds, AI fetched 178 fewer hours than
                  LRU but issued 70 more SQL calls. Fragmented gaps can cost
                  extra round trips.
                </p>
                <a
                  download="trial.json"
                  href={
                    "data:application/json," +
                    encodeURIComponent(JSON.stringify(rows))
                  }
                >
                  Download displayed results ↓
                </a>
                　
                <button onClick={() => save(undefined)}>Recorded trial</button>
              </section>
            </>
          )}
          {tab === 3 && (
            <div className="grid">
              {diag && (
                <>
                  <section>
                    <h2>Coordination · {diag.model}</h2>
                    <p>
                      {diag.load.active} active · {diag.load.flights} in flight
                      · {diag.load.shared} shared · {ms(diag.load.waitNs)}{" "}
                      waiting
                    </p>
                    <small>
                      {diag.load.errors} errors · {diag.load.overloaded}{" "}
                      overloads · {diag.load.timeouts} timeouts
                    </small>
                  </section>
                  <section>
                    <h2>Window length drift</h2>
                    <p>
                      {diag.drift.divergence === null
                        ? "Collecting observations"
                        : diag.drift.alarm
                          ? "Distribution shifted"
                          : "Within calibration"}{" "}
                      · {diag.drift.progress} / 500
                    </p>
                    <small>
                      Jensen–Shannon divergence{" "}
                      {diag.drift.divergence?.toFixed(5) ?? "—"} · threshold{" "}
                      {diag.drift.threshold?.toFixed(5) ?? "unavailable"}
                    </small>
                  </section>
                </>
              )}
              <section>
                <h1>Reference · {model?.version ?? "Model unavailable"}</h1>
                {model?.test && (
                  <>
                    <p>
                      Logistic regression · next {model.horizon} requests ·
                      4,000 requests per split
                    </p>
                    <p>
                      Shifted holdout · AUC {model.test.auc.toFixed(3)} · F1{" "}
                      {model.test.f1.toFixed(3)} · Brier{" "}
                      {model.test.brier.toFixed(3)}
                    </p>
                    {model.features.map((f, i) => (
                      <code key={f}>
                        {f}　{model.weights[i].toFixed(4)}
                      </code>
                    ))}
                  </>
                )}
                <p>
                  {s?.predictions} predictions · {s?.fallback} fallbacks ·{" "}
                  {s && (s.inferenceNs / 1e6).toFixed(2)} ms cumulative
                </p>
              </section>
              <section>
                <h2>Request lifecycle</h2>
                {[
                  "Validate filters and UTC boundaries",
                  "Look up signature and hourly keys",
                  "Combine gaps and fetch PostgreSQL aggregates",
                  "Merge by hour, including empty buckets",
                  "Score retention independently of returned data",
                ].map((t, i) => (
                  <p key={t}>
                    <em>0{i + 1}</em>　{t}
                  </p>
                ))}
                <small>
                  Managed writes clear every cached interval. External updates
                  are unsupported.
                </small>
              </section>
            </div>
          )}
        </fieldset>
        <footer>
          SALES.V1　 /　 UTC　 /　 {diag?.model ?? "Offline"}{" "}
          <button className="right" onClick={() => run(async () => {})}>
            Refresh snapshot
          </button>
        </footer>
      </main>
    </>
  );
}
createRoot(document.getElementById("root")!).render(<App />);
