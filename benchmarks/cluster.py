"""Local, single-writer research router for compose.research.yaml only."""
from collections import Counter
from datetime import datetime, timedelta, timezone
from hashlib import blake2b
from http.client import HTTPConnection, HTTPException
import json
import math
from pathlib import Path
import random
import subprocess
import sys
from threading import RLock
import time

BASE = datetime(2026,1,1,tzinfo=timezone.utc)
ERRORS = (OSError, HTTPException, ValueError)


def request(node, route, payload=None, timeout=5):
    if node not in range(4):
        raise ValueError("unknown owner")
    conn = HTTPConnection("127.0.0.1", 18090+node, timeout=timeout)
    try:
        conn.request("GET" if payload is None else "POST", "/api/"+route,
                     None if payload is None else json.dumps(payload),
                     {"Content-Type":"application/json","X-Chronos":"1"})
        res = conn.getresponse()
        data = res.read(2_000_001)
        if res.status != 200 or len(data)>2_000_000:
            raise OSError(res.status)
        return (json.loads(data) if data else None),len(data)
    finally:
        conn.close()


def wait(node):
    for _ in range(60):
        try:
            request(node,"cache/stats",timeout=1)
            return
        except ERRORS:
            time.sleep(1)
    raise TimeoutError(node)


def score(key,node):
    return blake2b(f"{key}/{node}".encode(),digest_size=8).digest()


def owner(nodes,key):
    return max(nodes,key=lambda n:score(key,n))


def body(first,end,region):
    if not 0<=first<end<=744 or region not in ("east","west","north","south",""):
        raise ValueError("invalid range or region")
    return dict(start=(BASE+timedelta(hours=first)).isoformat(),
                end=(BASE+timedelta(hours=end)).isoformat(),
                op="SUM",filters={"region":region} if region else {})


def fetch(node,a,b,region):
    result,size=request(node,"query",body(a,b,region))
    trace=result["trace"]
    if trace["first"]!=a or len(trace["rows"])!=b-a:
        raise ValueError("bad response")
    return trace,size


class Router:
    def __init__(self,mode):
        if mode not in ("signature","time","hybrid"):
            raise ValueError(mode)
        self.mode=mode
        self.members=()
        self.epoch=0
        self.frozen=False
        self.lock=RLock()
        self.stats=Counter()
        request(0,"policies/select?policy=NONE",{})

    def configure(self,nodes,hours):
        with self.lock:
            if self.frozen:
                raise RuntimeError("ambiguous write")
            self.members=()
            self.epoch+=1
            if not set(nodes)<={1,2,3} or not 1<=hours<=4096:
                raise ValueError("membership")
            self.hours=hours
            for node in sorted(set(nodes)):
                try:
                    request(node,f"policies/select?policy=LRU&planner=DP&hours={hours}",{})
                    self.members+= (node,)
                except ERRORS:
                    self.stats["fenced"]+=1

    def adjust(self,cents):
        with self.lock:
            if self.frozen or not 1<=cents<=100000:
                raise ValueError("write blocked")
            nodes,self.members=self.members,()
            self.frozen=True
            if request(0,f"adjust?id=1&cents={cents}",{})[0]!=1:
                raise RuntimeError("unknown write status")
            self.frozen=False
            self.configure(nodes,self.hours)

    def plan(self,a,b,region):
        parts=[]
        cut=a
        while cut<b:
            boundary=b if self.mode=="signature" else min(b,(cut//24+1)*24)
            key=region if self.mode=="signature" else (cut//24 if self.mode=="time" else (region,cut//24))
            node=owner(self.members,key)
            if parts and parts[-1][0]==node:
                parts[-1]=(node,parts[-1][1],boundary)
            else:
                parts.append((node,cut,boundary))
            if len(parts)>8:
                return []
            cut=boundary
        return parts

    def query(self,a,b,region,version=None):
        body(a,b,region)
        with self.lock:
            if self.frozen:
                raise RuntimeError("ambiguous write")
            if version is not None and version!=self.epoch:
                raise ValueError("stale membership")
            before=time.perf_counter_ns()
            parts=self.plan(a,b,region) if self.members else []
            self.stats["routingNs"]+=time.perf_counter_ns()-before
            rows=[]
            for node,lo,hi in parts:
                try:
                    response,size=fetch(node,lo,hi,region)
                except ERRORS:
                    self.members=tuple(n for n in self.members if n!=node)
                    self.epoch+=1
                    self.stats["fenced"]+=1
                    break
                m=response["metrics"]
                self.stats[f"node{node}"]+=1
                self.stats["bytes"]+=size
                self.stats["calls"]+=m["calls"]
                self.stats["hitHours"]+=m["hits"]
                self.stats["hours"]+=m["retrieved"]
                rows.extend(response["rows"])
            if len(rows)==b-a:
                return rows
            self.stats["fallback"]+=1
            result,size=fetch(0,a,b,region)
            self.stats["calls"]+=result["metrics"]["calls"]
            self.stats["bytes"]+=size
            return result["rows"]


def faults():
    r=Router("signature")
    r.configure([1],48)
    assert r.members==(1,)
    original=r.query(0,12,"")
    version=r.epoch
    def compose(*args):
        subprocess.run(["docker","compose","-f","compose.research.yaml",*args,"n1"],check=True,timeout=40)
    try:
        compose("stop","-t","5")
        begin=time.perf_counter()
        assert r.query(0,12,"")==original and r.stats["fallback"]==1
        fallback_ms=1000*(time.perf_counter()-begin)
        try:
            r.query(0,12,"",version)
            raise AssertionError("stale table accepted")
        except ValueError:
            pass
        r.adjust(42)
        fresh=r.query(0,12,"")
        assert fresh!=original
    finally:
        begin=time.perf_counter()
        compose("start")
        wait(1)
    try:
        r.configure([1],48)
        assert r.members==(1,) and r.query(0,12,"")==fresh
        recovery_ms=1000*(time.perf_counter()-begin)
        for _ in range(2):
            request(1,"cache/reset",{})
        assert r.query(0,12,"")==fresh
    finally:
        r.adjust(4829)
    assert r.query(0,12,"")==original
    return dict(fallback_ms=fallback_ms,recovery_ms=recovery_ms,epoch=r.epoch,**r.stats)


def study():
    for node in range(4):
        wait(node)
    request(0,"policies/select?policy=NONE",{})
    regions=["","east","west","north","south"]
    truth={region:fetch(0,0,744,region)[0]["rows"] for region in regions}
    results=[]
    for seed in [871,872]:
        rand=random.Random(seed)
        queries=[(rand.randrange(72),rand.choice(regions) if i%3==0 else "") for i in range(60)]
        configs=[(n,each,mode) for n in (1,2,3) for each in sorted({96,96//n})
                 for mode in ("signature","time","hybrid")]
        for n,each,mode in configs if seed%2 else reversed(configs):
            r=Router(mode)
            r.configure(range(1,n+1),each)
            assert len(r.members)==n
            lat=[]
            for start,region in queries:
                begin=time.perf_counter()
                rows=r.query(start,start+12,region)
                lat.append((time.perf_counter()-begin)*1000)
                assert rows==truth[region][start:start+12]
            assert not r.stats["fallback"]
            results.append(dict(seed=seed,n=n,each=each,mode=mode,verified=len(lat),
                                rate=len(lat)*1000/sum(lat),p95=sorted(lat)[math.ceil(.95*len(lat))-1],
                                **r.stats))
            print(seed,n,each,mode,r.stats["calls"],flush=True)
    return results


if __name__=="__main__":
    out=Path("backend/target")
    if "--faults" in sys.argv:
        (out/"faults.json").write_text(json.dumps(faults(),indent=2))
    else:
        (out/"cluster.json").write_text(json.dumps(study(),indent=2))
