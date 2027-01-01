"""Audit the call decomposition against independent raw-gap geometry."""
import gzip
import json
from collections import Counter
from pathlib import Path

ROOT = Path(__file__).parent


def decompose(rows):
    gaps = Counter()
    extra = cold = read = redundant = 0
    for r in rows:
        t = r["trace"]
        k = len(t["gaps"])
        assert t["missing"] == sum(g["to"] - g["from"] for g in t["gaps"])
        assert t["calls"] == (k if k <= 4 else 1)
        assert t["retrieved"] == t["missing"] + t["redundant"]
        gaps[min(k, 5)] += 1
        cold += int(k > 0)
        extra += max(0, t["calls"] - 1)
        read += t["retrieved"]
        redundant += t["redundant"]
    return dict(histogram=[gaps[k] for k in range(6)], nonfull=cold, extra=extra,
                calls=cold + extra, retrieved=read, redundant=redundant)


def main():
    with gzip.open(ROOT / "v0.2/gaps.ndjson.gz") as f:
        records = list(map(json.loads, f))
    assert len(records) == 10000
    summary = {}
    for p in ("NONE", "EXACT", "LRU", "COST", "AI"):
        group = [r for r in records if r["policy"] == p]
        assert len(group) == 2000
        summary[p] = dict(all=decompose(group), families={
            w: decompose(r for r in group if r["work"] == w)
            for w in sorted(set(r["work"] for r in group))})
        print(p, summary[p]["all"])
    for w in summary["AI"]["families"]:
        print(w, *(summary["AI"]["families"][w][k]-summary["LRU"]["families"][w][k]
                   for k in ("nonfull", "extra")))
    (ROOT / "v0.2/summary.json").write_text(json.dumps(summary, indent=2)+"\n")
    print(next(r for r in records if r["policy"] == "AI" and r["trace"]["calls"] == 4))


if __name__ == "__main__":
    main()
