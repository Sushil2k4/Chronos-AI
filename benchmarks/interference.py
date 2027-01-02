"""Descriptive paired resampling across six independent starts, not individual requests."""
import json
from pathlib import Path
from random import Random
from statistics import mean
from sys import argv


def summarize(path):
    data = [json.loads(line) for line in Path(path).read_text().splitlines()]
    assert len(data) == 24
    trials = {(r["seed"],r["pauseMs"],r["enabled"]):r for r in data}
    assert len(trials) == len(data)
    for r in data:
        assert r["backgroundCalls"] <= 20 and r["backgroundHours"] <= 80
        if not r["enabled"]:
            assert r["calls"] == 96 and r["hours"] == 107
    for pause in (0,16):
        print(f"Pause {pause} ms | means and paired on-minus-off bootstrap intervals")
        for field in ("calls","hours","full","backgroundCalls","refused","p95","foregroundNs","wallNs"):
            pairs = [(trials[seed,pause,False][field],trials[seed,pause,True][field])
                     for seed in range(881,887)]
            diff = [b-a for a,b in pairs]
            rng = Random(893)
            draws = sorted(sum(rng.choices(diff,k=6))/6 for _ in range(5000))
            print(field, *(round(mean(values),3) for values in zip(*pairs)),
                  "delta",round(mean(diff),3),"interval",round(draws[124],3),round(draws[4874],3))


if __name__ == "__main__":
    summarize(argv[1])
