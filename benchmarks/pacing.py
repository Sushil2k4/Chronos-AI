"""Report paired timing and work without averaging across arrival regimes."""
import json
from pathlib import Path
from statistics import mean
from sys import argv

def report(path):
    rows=[json.loads(line) for line in Path(path).read_text().splitlines()]
    by={(r["stepUs"],r["seed"],r["edge"]):r for r in rows}
    assert len(by)==len(rows)==72
    print("target_us gap_ms late95_ms exact_calls edge_calls edge_hours edge_joins exact_due95 edge_due95 edge_faster_pairs")
    for step in [0,250,500,1000,2000,4000]:
        exact,edge=([by[step,s,flag] for s in range(901,907)] for flag in (False,True))
        assert all(r["calls"]==64 and r["hours"]==1024 for r in exact)
        assert all(0<r["calls"]<=64 and 184<=r["hours"]<=1024 for r in edge)
        def avg(block,key):
            return round(mean(r[key] for r in block),3)
        print(step,avg(exact+edge,"arrivalGapMs"),avg(exact+edge,"late95"),
              avg(exact,"calls"),avg(edge,"calls"),avg(edge,"hours"),avg(edge,"joins"),
              avg(exact,"deadline95"),avg(edge,"deadline95"),
              sum(b["deadline95"]<a["deadline95"] for a,b in zip(exact,edge)))

if __name__=="__main__":
    report(argv[1])
