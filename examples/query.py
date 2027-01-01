"""Run with Python 3 against the local Docker lab. No external packages."""
import json
from urllib.request import Request, urlopen

for start, end in [("01T00", "02T00"), ("01T06", "02T06")]:
    body = dict(start=f"2026-01-{start}:00:00Z", end=f"2026-01-{end}:00:00Z",
                op="AVG", filters={"category": "books"})
    request = Request("http://127.0.0.1:8090/api/query", json.dumps(body).encode(),
                      {"Content-Type": "application/json", "X-Chronos": "1"})
    with urlopen(request, timeout=30) as response:
        answer = json.load(response)
    assert len(answer["values"]) == 24
    print(body["start"], answer["trace"]["metrics"], answer["values"][:3])
