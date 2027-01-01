"""Build the public replay from the saved PostgreSQL trials only."""
import json
from pathlib import Path

root = Path(__file__).resolve().parents[1]
data = []
for study in ["planner", "retention", "forest"]:
    for line in (root / "benchmarks/v0.2" / (study+".ndjson")).read_text().splitlines():
        r = json.loads(line)
        s = r["stats"]
        if study == "planner" and s["policy"] != "AI":
            continue
        assert s["requests"] == 60
        data.append([study, r["hours"], r["family"],
                     r["mode"] if study == "planner" else s["policy"],
                     s["calls"], s["retrieved"], r["p95"], s["dbNs"]/1e6])
assert len(data) == 500
(root / "docs/trials.json").write_text(json.dumps(data, separators=(",", ":"))+"\n")
