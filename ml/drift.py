"""Calibrate a fixed 500-request range-length monitor against the training mix."""
import json
from pathlib import Path
import numpy as np
from train import trace

WINDOW = 500


def profile(requests):
    return np.histogram([len(q) for q in requests], bins=[0, 7, 13, 25, 745])[0]/len(requests)


def js(p, q):
    m = (p+q)/2
    return sum(v*np.log(v/m[i])/2 for a in (p, q) for i, v in enumerate(a) if v)


def main():
    ref = profile(list(trace(71)))
    threshold = max(js(ref, profile(list(trace(seed, WINDOW)))) for seed in range(200, 300))
    alarms, delays = 0, []
    for seed in range(500, 600):
        req = list(trace(seed, 2*WINDOW))
        alarms += int(js(ref, profile(req[:WINDOW])) > threshold)
        # Switch after 300 requests in the first block.
        req[300:] = [range(48)]*(len(req)-300)
        for end in [500, 1000]:
            if js(ref, profile(req[end-WINDOW:end])) > threshold:
                delays.append(end-300)
                break
    data = dict(reference=ref.tolist(), threshold=threshold, falseAlarms=alarms,
                trials=100, detections=len(delays), meanDelay=float(np.mean(delays)))
    print(data)
    path = Path(__file__).resolve().parents[1]/"backend/src/main/resources/drift.json"
    path.write_text(json.dumps(data, indent=2)+"\n")


if __name__ == "__main__":
    main()
