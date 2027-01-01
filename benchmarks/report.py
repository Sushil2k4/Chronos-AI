"""Aggregate counters across runs. Tail column is mean trial p95."""
import json
from statistics import mean
from pathlib import Path

for file in sorted(Path(__file__).parent.glob("results/*.json")):
    results = json.loads(file.read_text())
    assert len(results) == 100 and all(r["mismatches"] == 0 for r in results)
    print("###", file.stem, "\n")
    print("| Policy | Full % | Partial % | Bucket % | Calls | Retrieved | Mean p95 ms | Predict ns/bucket |")
    print("|---|---:|---:|---:|---:|---:|---:|---:|")
    for policy in ["NONE", "EXACT", "LRU", "COST", "AI"]:
        runs = [r for r in results if r["stats"]["policy"] == policy]

        def total(k):
            return sum(r["stats"][k] for r in runs)

        pct = 100 / total("requests")
        overhead = total("inferenceNs") / max(1, total("predictions"))
        print(f"| {policy} | {total('full')*pct:.2f} | {total('partial')*pct:.2f} "
              f"| {100*total('reused')/total('requested'):.2f} | {total('calls')} "
              f"| {total('retrieved')} | {mean(r['p95Ms'] for r in runs):.4f} | {overhead:.0f} |")
    print()
