"""Public aggregate snapshot from versioned experiments. No database access."""
from collections import defaultdict
import json
from pathlib import Path
from statistics import mean

root=Path(__file__).resolve().parent
base=root/"v0.3"

def rows(name):
    return [json.loads(line) for line in (base/(name+".ndjson")).read_text().splitlines()]

def group(name, columns, sums, averages):
    groups=defaultdict(list)
    for r in rows(name):
        groups[tuple(r[c] for c in columns)].append(r)
    out=[]
    for key,pair in sorted(groups.items()):
        assert len(pair)==2 and pair[0]["seed"]!=pair[1]["seed"]
        result=dict(zip(columns,key))
        result.update({k:sum(r[k] for r in pair) for k in sums})
        result.update({k:round(mean(r[k] for r in pair),3) for k in averages})
        out.append(result)
    return out

def snapshot():
    arrival=group("arrivals",["scenario","workers","mode"],["calls","hours","rejected","verified"],["p95","queue95"])
    prefetch=group("budget",["family","enabled"],["calls","speculative","useful","wasted","hours"],["p95"])
    decisions=[]
    for r in rows("control"):
        d=r["decision"]
        if not d or r["seed"]!=821:
            continue
        c=d["context"]
        decisions.append([r["capacity"],r["mode"],d["block"],d["incumbent"],d["next"],d["reason"],
                          round(c["overlap"],3),round(c["repeats"],3),round(c["partial"],3),r["calls"]])
    models=json.loads((base/"candidate.json").read_text())["training"]
    evidence=json.loads((base/"validation.json").read_text())["results"]
    return dict(arrivals=arrival,prefetch=prefetch,decisions=decisions,
                models=[models[k]["brier"] for k in ("champion","candidate")],validation=evidence,
                cluster=json.loads((base/"cluster.json").read_text()),
                failure=json.loads((base/"faults.json").read_text()))

if __name__=="__main__":
    (root.parent/"docs"/"phase2.json").write_text(json.dumps(snapshot(),separators=(",",":"))+"\n")
