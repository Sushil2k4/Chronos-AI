"""Offline cost estimators. No query result is used as an input feature."""
from pathlib import Path
import json
import time

import numpy as np
from sklearn.ensemble import GradientBoostingRegressor
from sklearn.linear_model import LinearRegression

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "benchmarks/v0.2"


def metrics(error):
    return dict(mae=np.abs(error).mean(), median=np.median(np.abs(error)),
                rmse=np.sqrt(np.mean(error**2)))


def main():
    rows = [json.loads(line) for line in (OUT / "calibration.ndjson").read_text().splitlines()]
    x = np.array([[r["hours"], int(r["sparse"])] for r in rows])
    y = np.array([r["ns"] for r in rows])
    report, coefficients = {}, {}
    for sparse in [0, 1]:
        mask = x[:, 1] == sparse
        train = mask & (np.arange(len(x)) < 400)
        test = mask & ~train
        a, b = x[train, :1], y[train]
        z = x[test, :1]
        linear = LinearRegression(positive=True).fit(a, b)
        tree = GradientBoostingRegressor(loss="absolute_error", random_state=71,
                                         n_estimators=30, max_depth=2).fit(a, b)
        functions = dict(constant=lambda v: np.full(len(v), np.median(b)),
                         analytical=lambda v: 2519400 + (v[:, 0]-1)*761000/127,
                         linear=linear.predict, boosted=tree.predict)
        family = "sparse" if sparse else "dense"
        coefficients[family] = [linear.intercept_, linear.coef_[0]]
        report[family] = {}
        for name, predict in functions.items():
            err = predict(z)-y[test]
            start = time.perf_counter_ns()
            for i in range(300):
                predict(z[i % len(z)].reshape(1, 1))
            report[family][name] = dict(**metrics(err), samples=int(test.sum()),
                                       predictionNs=(time.perf_counter_ns()-start)/300)
    print(coefficients)
    print(report)
    (OUT / "cost.json").write_text(json.dumps(report, indent=2)+"\n")
    model = dict(version="cost-1", **coefficients)
    (ROOT / "backend/src/main/resources/cost.json").write_text(json.dumps(model, indent=2)+"\n")


if __name__ == "__main__":
    main()
