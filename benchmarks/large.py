"""Standalone bounded SQL sensitivity study. No host mounts or published ports."""
import json
from pathlib import Path
import subprocess
import time


def run(size):
    if size not in (5_000_000,10_000_000):
        raise ValueError(size)
    container=subprocess.check_output([
        "docker","run","--rm","-d","--network","none","--memory","384m","--memory-swap","384m",
        "--cpus","1","-e","POSTGRES_HOST_AUTH_METHOD=trust","postgres:17.7-alpine",
        "-c","listen_addresses=","-c","shared_buffers=32MB","-c","work_mem=4MB",
        "-c","maintenance_work_mem=32MB","-c","max_parallel_workers_per_gather=0"],text=True).strip()
    try:
        for _ in range(60):
            if not subprocess.run(["docker","exec",container,"pg_isready","-U","postgres"],capture_output=True).returncode:
                time.sleep(2)
                break
            time.sleep(1)
        sql=Path("database/001.sql").read_text()
        sql=sql[sql.index("CREATE TABLE sales"):sql.index("CREATE INDEX sales_ts")]
        sql=sql.replace("CREATE TABLE sales","CREATE TEMP TABLE sales").replace(":'rows'",str(size))
        program=["set statement_timeout='180s';",sql,"analyze sales;"]
        cases=[]
        for stage,ddl in [("primary",""),("time","create index sales_ts on sales(ts);"),
                          ("compound","create index sales_region_time on sales(region,ts);")]:
            program.append(ddl)
            for repeat in range(2):
                for sparse in ([False,True] if repeat==0 else [True,False]):
                    statement="""select count(*),sum(cents) from sales where
                      ts>='2026-01-03 00:00:00+00' and ts<'2026-01-03 12:00:00+00'"""
                    if sparse:
                        statement+=" and region='west' and category='tech' and event='return'"
                    program.append("explain (analyze,buffers,format json) "+statement+";")
                    program.append("select json_build_array(n,s) from ("+statement.replace("count(*),sum(cents)","count(*) n,sum(cents) s")+") t;")
                    cases.append((stage,repeat,sparse))
        start=time.monotonic()
        result=subprocess.run(["docker","exec","-i",container,"psql","-U","postgres","-XqAt","-v","ON_ERROR_STOP=1"],
                              input="\n".join(program),timeout=420,stdout=subprocess.PIPE,text=True,check=True)
        stream=result.stdout.strip()
        decoder=json.JSONDecoder()
        truth={}
        rows=[]
        for stage,repeat,sparse in cases:
            plans,end=decoder.raw_decode(stream)
            stream=stream[end:].lstrip()
            values,end=decoder.raw_decode(stream)
            stream=stream[end:].lstrip()
            assert values==truth.setdefault(sparse,values)
            plan=plans[0]
            rows.append(dict(index=stage,repeat=repeat,sparse=sparse,answer=values,
                        ms=plan["Execution Time"],scan=plan["Plan"]["Plans"][0]["Node Type"],
                        localReads=plan["Plan"]["Local Read Blocks"]))
        assert not stream
        Path(f"backend/target/sql-{size}.json").write_text(json.dumps(
            dict(rows=size,seconds=time.monotonic()-start,trials=rows),indent=2))
        print(size,len(rows),"verified",flush=True)
    finally:
        subprocess.run(["docker","stop","-t","8",container],check=True,timeout=30)


if __name__=="__main__":
    for size in (5_000_000,10_000_000):
        run(size)
