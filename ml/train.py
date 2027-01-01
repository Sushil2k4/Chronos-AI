"""Deterministic synthetic access history and censored reuse labels."""
from collections import OrderedDict
from pathlib import Path
import json
import random

import numpy as np
from sklearn.linear_model import LogisticRegression
from sklearn.ensemble import HistGradientBoostingClassifier
from sklearn.preprocessing import StandardScaler
from sklearn.metrics import (average_precision_score, roc_auc_score, precision_score,
                             recall_score, f1_score, brier_score_loss)

FEATURES = ["logGap", "logPrior", "logLength", "position"]
SEEDS = [71, 207, 991]


def trace(seed, size=4000):
    rng = random.Random(seed)
    for t in range(size):
        regime = (t // 100) % 5
        start, length = [
            (rng.randrange(8) * 24, 12),
            (t % 650, 24),
            (rng.randrange(700), rng.randint(1, 36)),
            (rng.randrange(40) + (t // 40 % 4) * 100, 6),
            (rng.randrange(500), 96 if t % 15 == 0 else 4)
        ][regime]
        if seed == SEEDS[-1] and t >= size // 2:
            start = 500 + rng.randrange(120)
            length = rng.choice([2, 8, 48])
        yield range(start, start + length)


def dataset(requests, horizon):
    history = OrderedDict()
    xs, ys = [], []
    for t, hours in enumerate(requests):
        if t + horizon >= len(requests):
            break
        future = set().union(*requests[t+1:t+horizon+1])
        for i, key in enumerate(hours):
            last, count = history.pop(key, (t-1000, 0))
            xs.append([np.log1p(min(t-last, 1000)), np.log1p(count),
                       np.log1p(len(hours)), i / len(hours)])
            ys.append(int(key in future))
            history[key] = t, count+1
            if len(history) > 8192:
                history.popitem(last=False)
    return np.asarray(xs), np.asarray(ys)


def evaluate(y, p):
    pred = p >= 0.5
    brier = brier_score_loss(y, p)
    return dict(precision=precision_score(y, pred, zero_division=0),
                recall=recall_score(y, pred), f1=f1_score(y, pred),
                auc=roc_auc_score(y, p), averagePrecision=average_precision_score(y, p),
                brier=brier, skill=1-brier/y.var(), examples=len(y))


def train():
    validation = {}
    for horizon in (8, 16, 32):
        x, y = dataset(list(trace(SEEDS[0])), horizon)
        xv, yv = dataset(list(trace(SEEDS[1])), horizon)
        scaler = StandardScaler().fit(x)
        lr = LogisticRegression().fit(scaler.transform(x), y)
        validation[str(horizon)] = evaluate(yv, lr.predict_proba(scaler.transform(xv))[:, 1])
    h = int(max(validation, key=lambda k: validation[k]["skill"]))
    x, y = dataset(list(trace(SEEDS[0])), h)
    test, target = dataset(list(trace(SEEDS[2])), h)
    scaler = StandardScaler().fit(x)
    lr = LogisticRegression().fit(scaler.transform(x), y)
    p = lr.predict_proba(scaler.transform(test))[:, 1]
    tree = HistGradientBoostingClassifier(max_iter=40, random_state=71,
                                          early_stopping=False).fit(x, y)
    model = dict(version="reuse-1", features=FEATURES, horizon=h, seeds=SEEDS,
                 requestsPerSplit=4000, validation=validation, test=evaluate(target, p),
                 challenger=evaluate(target, tree.predict_proba(test)[:, 1]),
                 mean=scaler.mean_.tolist(), scale=scaler.scale_.tolist(),
                 weights=lr.coef_[0].tolist(), bias=lr.intercept_[0],
                 vectors=[dict(x=test[i].tolist(), p=p[i]) for i in range(0, len(p), 3001)])
    root = Path(__file__).resolve().parents[1]
    (root / "backend/src/main/resources/reuse.json").write_text(
        json.dumps(model, indent=2, allow_nan=False) + "\n")
    print(h, model["test"], model["challenger"])


if __name__ == "__main__":
    train()
