"""Manual, bounded development cycle. One writer per local registry."""
import os
for key in ("OMP_NUM_THREADS", "MKL_NUM_THREADS", "OPENBLAS_NUM_THREADS"):
    os.environ[key] = "1"

import hashlib
import json
import math
from pathlib import Path
import sys
import tempfile
from time import perf_counter
import numpy as np
from sklearn.linear_model import LogisticRegression
from sklearn.preprocessing import StandardScaler
from train import FEATURES, dataset, evaluate

ROOT = Path(__file__).resolve().parents[1] / "backend"
OUT = ROOT / "target"
BASE = ROOT / "src/main/resources/reuse.json"


def digest(data):
    return hashlib.sha256(data).hexdigest()


def atomic(path, obj):
    data = json.dumps(obj, allow_nan=False, indent=2).encode()
    with tempfile.NamedTemporaryFile(dir=path.parent, delete=False) as f:
        f.write(data)
        f.flush()
        os.fsync(f.fileno())
    try:
        os.replace(f.name, path)
    finally:
        Path(f.name).unlink(missing_ok=True)


def validate(m):
    if m["version"] != "reuse-1" or m["features"] != FEATURES or m["horizon"] != 8:
        raise ValueError("schema")
    for key in ("mean", "scale", "weights"):
        if len(m[key]) != 4 or not all(math.isfinite(x) for x in m[key]):
            raise ValueError("parameters")
    if min(m["scale"]) <= 0 or not math.isfinite(m["bias"]):
        raise ValueError("scale or intercept")


def score(m, x, y):
    validate(m)
    logits = ((x - m["mean"]) / m["scale"]) @ m["weights"] + m["bias"]
    return evaluate(y, 1/(1+np.exp(-logits)))


def train():
    raw = (OUT / "demand.json").read_bytes()
    rows = json.loads(raw)
    if len(rows) != 1800 or [r["sequence"] for r in rows] != list(range(1,1801)):
        raise ValueError("trace")
    requests = [[(r["signature"], h) for h in range(r["first"], r["first"]+r["length"])] for r in rows]
    start = perf_counter()
    x,y = dataset(requests[:1200],8)
    xv,yv = dataset(requests[1200:],8)
    scaler = StandardScaler().fit(x)
    lr = LogisticRegression(max_iter=150).fit(scaler.transform(x), y)
    m = dict(version="reuse-1",features=FEATURES,horizon=8,mean=scaler.mean_.tolist(),
             scale=scaler.scale_.tolist(),weights=lr.coef_[0].tolist(),bias=float(lr.intercept_[0]))
    elapsed = perf_counter()-start
    base = json.loads(BASE.read_bytes())
    m["training"] = dict(family="logistic",dataset="demand-1",trace=digest(raw),seed=841,
                         maxIterations=150,train=1200,validation=600,seconds=elapsed,
                         champion=score(base,xv,yv),candidate=score(m,xv,yv))
    atomic(OUT/"candidate.json",m)
    print(m["training"])


def approved(model, results):
    validate(model)
    t = model["training"]
    if not (0 <= t["candidate"]["brier"] <= t["champion"]["brier"] <= 1):
        return False
    if len(results)!=4:
        return False
    for cap in (24,96):
        arms = {r["champion"]:r for r in results if r["capacity"]==cap}
        if set(arms)!={False,True}:
            return False
        c,b = arms[False],arms[True]
        if not all(r["requests"]==600 and 0<r["work"]<1e14 and 0<r["ns"]<1e9 for r in (b,c)):
            return False
        if c["work"] > .98*b["work"] or c["ns"] > 1.25*b["ns"]:
            return False
    return True


def entry(raw):
    model=json.loads(raw)
    validate(model)
    return {"id":digest(raw),"model":model,"checksum":digest(json.dumps(model,sort_keys=True).encode())}


def check(item):
    validate(item["model"])
    if digest(json.dumps(item["model"],sort_keys=True).encode())!=item["checksum"]:
        raise ValueError("catalog integrity")


def transition(path, base, raw=None, report=None, rollback=False):
    state=json.loads(path.read_bytes()) if path.exists() else {"active":entry(base)}
    check(state["active"])
    if rollback:
        check(state["previous"])
        state["active"],state["previous"]=state["previous"],state["active"]
        state["status"]="rolled-back"
    else:
        candidate=entry(raw)
        if candidate["id"]!=report["digest"] or state["active"]["id"]!=digest(base):
            raise ValueError("incompatible validation")
        passed=approved(candidate["model"],report["results"])
        state.update(status="promoted" if passed else "rejected",evaluation=report)
        if passed:
            state["previous"],state["active"]=state["active"],candidate
        else:
            state["rejected"]=candidate["id"]
    atomic(path,state)
    return state["status"]


if __name__=="__main__":
    command=sys.argv[1]
    path=OUT/"registry.json"
    if command=="train":
        train()
    elif command=="evaluate":
        print(transition(path,BASE.read_bytes(),(OUT/"candidate.json").read_bytes(),
                         json.loads((OUT/"validation.json").read_bytes())))
    elif command=="rollback":
        print(transition(path,BASE.read_bytes(),rollback=True))
    else:
        raise ValueError("expected train, evaluate or rollback")
