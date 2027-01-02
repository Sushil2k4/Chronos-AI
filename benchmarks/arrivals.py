"""Validate the factorial core plus the targeted eight-worker ablations."""
import json
from pathlib import Path
from statistics import mean
from sys import argv

def summarize(path):
    rows = [json.loads(s) for s in Path(path).read_text().splitlines()]
    groups = {}
    for r in rows:
        assert r["verified"] + r["rejected"] == 32
        assert r["workers"] == 32 or not r["rejected"]
        assert r["poolPeak"] <= 4
        assert 0 <= r["redundant"] <= r["hours"]
        if r["scenario"] in ("WARM", "WARM_STAGGER"):
            assert not r["calls"]
        key = (r["scenario"], r["workers"], r["mode"])
        groups.setdefault(key, []).append(r)
    assert len(groups) == 164
    print("Trials", len(rows), "verified", sum(r["verified"] for r in rows),
          "rejected", sum(r["rejected"] for r in rows), "timeouts", sum(r["timeout"] for r in rows))
    print("scenario workers mode calls hours joins avg_p95_ms queue95_ms wait_ms acquire_ms")
    for key, pair in groups.items():
        assert sorted(r["seed"] for r in pair) == [811,812]
        def total(field):
            return sum(r[field] for r in pair)
        if len(argv) < 3 or key[1] == int(argv[2]):
            print(*key, total("calls"), total("hours"), total("joins"),
                  *(round(mean(r[field] for r in pair),2) for field in ("p95","queue95")),
                  *(round(total(field)/1e6,2) for field in ("waitNs","acquireNs")))

if __name__ == "__main__":
    summarize(argv[1])
