import json
from pathlib import Path
from statistics import mean
import sys


def summarize(path):
    rows = [json.loads(line) for line in Path(path).read_text().splitlines()]
    assert len(rows) == 24
    print("| Offsets | Workers | Edge sharing | Calls | Hours | Mean p95 ms | Mean req/s |")
    print("|---|---:|---|---:|---:|---:|---:|")
    for tight in (True, False):
        for workers in (2, 4, 8):
            for share in (False, True):
                trials = [r for r in rows if (r["tight"], r["workers"], r["share"])
                          == (tight, workers, share)]
                assert {r["seed"] for r in trials} == {705, 706}
                for r in trials:
                    assert r["hours"] + (r["physical"] or {}).get("joinedHours", 0) == 3840
                    assert r["calls"] <= 160
                print("|", "1 h" if tight else "25 h", "|", workers, "|",
                      "on" if share else "off", "|", sum(r["calls"] for r in trials), "|",
                      sum(r["hours"] for r in trials), "|",
                      f"{mean(r['p95'] for r in trials):.3f}", "|",
                      round(mean(r["rate"] for r in trials)), "|")


if __name__ == "__main__":
    summarize(sys.argv[1])
