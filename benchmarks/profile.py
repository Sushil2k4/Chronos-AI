"""Summarize opt-in replay runs without retaining potentially sensitive JFR data."""
from pathlib import Path
import json
import sys


def summarize(folder):
    result = {}
    for mode in ("postgres", "simulation"):
        runs = json.loads((Path(folder) / (mode + ".json")).read_text())
        assert len(runs) == 100
        assert all(r["mismatches"] == 0 for r in runs)
        result[mode] = {
            "requests": sum(r["stats"]["requests"] + r["load"]["shared"] for r in runs),
            "mergeNs": sum(r["stats"]["mergeNs"] for r in runs),
            "dbNs": sum(r["stats"]["dbNs"] for r in runs),
            "mismatches": sum(r["mismatches"] for r in runs),
        }
    return result


if __name__ == "__main__":
    before, after = sys.argv[1:]
    print(json.dumps(dict(before=summarize(before), after=summarize(after)), indent=2))
