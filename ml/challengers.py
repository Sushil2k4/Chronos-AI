"""Research-only candidate models and bounded, causal trace generation."""
from collections import OrderedDict, deque
from pathlib import Path
import json
import pickle
import time

import numpy as np
from sklearn.ensemble import (RandomForestClassifier, HistGradientBoostingClassifier,
                              HistGradientBoostingRegressor)
from sklearn.linear_model import LogisticRegression
from sklearn.pipeline import make_pipeline
from sklearn.preprocessing import StandardScaler

from train import trace, evaluate

ROOT = Path(__file__).resolve().parents[1]
H = 8


def examples(requests):
    history = OrderedDict()
    result = []
    for t, hours in enumerate(requests[:-H]):
        recent = set().union(*requests[max(0, t-4):t])
        overlap = len(recent.intersection(hours))/len(hours)
        future = requests[t+1:t+H+1]
        for i, hour in enumerate(hours):
            count, times = history.pop(hour, (0, deque(maxlen=32)))
            gap = min(1000, t-times[-1]) if times else 1000
            features = [np.log1p(gap), np.log1p(count), np.log1p(len(hours)), i/len(hours),
                        sum(t-v <= 8 for v in times), sum(t-v <= 32 for v in times),
                        int(hour-1 in recent)+int(hour+1 in recent), overlap]
            times.append(t)
            history[hour] = count+1, times
            if len(history) > 8192:
                history.popitem(last=False)
            result.append((features, sum(hour in q for q in future)))
    x, y = zip(*result)
    return np.array(x), np.array(y)


def workload(seed, size, shift):
    requests = list(trace(seed, size))
    rng = np.random.default_rng(seed)
    if shift:
        for t in range(size//2, size):
            start = int(rng.integers(0, 60)) + (t-size//2)*400//size
            if t >= size*3//4:
                start = 540+int(rng.integers(0, 120))
            requests[t] = range(start, start+int(rng.choice([3, 9, 32])))
    return requests


def simulate(queries, scores, capacity):
    """Single-signature, unit cost, equal-size objects, one covering read on miss."""
    resident = OrderedDict()
    calls = hours = cursor = 0
    for t, query in enumerate(queries[:-H]):
        missing = []
        for key in query:
            if key in resident:
                resident.move_to_end(key)
                resident[key] = scores[cursor], t
            else:
                missing.append((key, scores[cursor]))
            cursor += 1
        if missing:
            calls += 1
            hours += missing[-1][0]-missing[0][0]+1
        for key, p in missing:
            if len(resident) == capacity:
                def aged(k):
                    score, seen = resident[k]
                    return score/(1+(t-seen)/16)
                victim = min(list(resident)[:16], key=aged)
                if p < aged(victim):
                    continue
                del resident[victim]
            resident[key] = p, t
    assert cursor == len(scores)
    return dict(calls=calls, retrieved=hours)


def main():
    from lightgbm import LGBMClassifier
    start = time.perf_counter()
    train, counts = examples(workload(1701, 2400, False))
    splits = {}
    for seed in (1702, 1703, 1704):
        req = workload(seed, 1200, seed != 1702)
        splits[seed] = (req, *examples(req))
    result = {"featureSeconds": time.perf_counter()-start, "models": {}}
    for name, width, model in [
        ("logistic", 4, make_pipeline(StandardScaler(), LogisticRegression())),
        ("extended", 8, make_pipeline(StandardScaler(), LogisticRegression())),
        ("forest", 4, RandomForestClassifier(n_estimators=16, max_depth=5, random_state=7)),
        ("boosted", 8, HistGradientBoostingClassifier(max_iter=40, early_stopping=False, random_state=7)),
        ("lightgbm", 8, LGBMClassifier(n_estimators=40, n_jobs=2, verbosity=-1, random_state=7)),
        ("futureCount", 8, HistGradientBoostingRegressor(max_iter=40, early_stopping=False, random_state=7))
    ]:
        regression = name == "futureCount"
        start = time.perf_counter()
        model.fit(train[:, :width], counts if regression else counts > 0)
        report = dict(trainSec=time.perf_counter()-start, pickleBytes=len(pickle.dumps(model)))
        result["models"][name] = report
        for seed, (queries, x, y) in splits.items():
            start = time.perf_counter_ns()
            p = (model.predict(x[:, :width]).clip(0, H) if regression else
                 model.predict_proba(x[:, :width])[:, 1])
            ns = (time.perf_counter_ns()-start)/len(p)
            stats = dict(mae=abs(p-y).mean()) if regression else evaluate((y > 0).astype(int), p)
            report[seed] = dict(**stats, batchNsPerRow=ns, cache={
                c: simulate(queries, p, c) for c in (24, 96)})
            if name == "forest" and seed == 1702:
                export(model, x[:, :width], p)
    path = ROOT / "benchmarks/v0.2/challengers.json"
    path.write_text(json.dumps(result, indent=2, allow_nan=False)+"\n")


def export(model, x, p):
    trees = []
    for estimator in model.estimators_:
        t = estimator.tree_
        proba = t.value[:, 0, 1]/t.value[:, 0].sum(axis=1)
        trees.append(dict(left=t.children_left.tolist(), right=t.children_right.tolist(),
                          features=t.feature.tolist(), cut=t.threshold.tolist(), p=proba.tolist()))
    data = dict(version="forest-1", trees=trees,
                vectors=[dict(x=x[i].tolist(), p=p[i]) for i in range(0, len(p), 777)])
    path = ROOT / "backend/src/main/resources/forest.json"
    path.write_text(json.dumps(data, allow_nan=False)+"\n")


if __name__ == "__main__":
    main()
