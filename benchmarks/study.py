"""Summarize complete, verified StudyTest trials. Units are milliseconds."""
import json
import sys
from collections import defaultdict
from pathlib import Path
from statistics import mean

for name in sys.argv[1:]:
    groups = defaultdict(list)
    for line in Path(name).read_text().splitlines():
        r = json.loads(line)
        assert r["stats"]["used"] <= r["hours"] * 480
        groups[(r["mode"], r["stats"]["policy"], r["hours"])].append(r)
    print("| Mode | Policy | Hours | N | Calls | Read | Redundant | DB ms | Mean p95 | Plan us/query |")
    print("|---|---|---:|---:|---:|---:|---:|---:|---:|---:|")
    for key, runs in sorted(groups.items()):
        assert len({(r["seed"], r["family"]) for r in runs}) == len(runs)
        def total(field):
            return sum(r["stats"][field] for r in runs)

        n = total("requests")
        print("|", " | ".join(map(str, key)), f"| {n} | {total('calls')} | {total('retrieved')} |",
              f"{sum(r['redundant'] for r in runs)} | {total('dbNs')/1e6:.1f} |",
              f"{mean(r['p95'] for r in runs):.3f} |",
              f"{sum(r['planningNs'] for r in runs)/1e3/n:.2f} |")
