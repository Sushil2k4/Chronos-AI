import json
import sys
from collections import defaultdict
from pathlib import Path
from statistics import mean

groups=defaultdict(list)
for line in Path(sys.argv[1]).read_text().splitlines():
    row=json.loads(line)
    groups[row["capacity"],row["mode"]].append(row)
assert len(groups)==16
print("capacity mode calls hours modeled_s inference_ms select_ms switches mean_p95ms")
for key, rows in sorted(groups.items()):
    assert len(rows)==120 and {r["seed"] for r in rows}=={821,822}
    def total(k):
        return sum(r[k] for r in rows)
    changes=sum(1 for r in rows if (d:=r["decision"]) and d["incumbent"]!=d["next"])
    print(*key,total("calls"),total("hours"),round(total("work")/1e9,3),
          round(total("inference")/1e6,2),round(total("overhead")/1e6,2),changes,
          round(mean(r["p95"] for r in rows),4))
