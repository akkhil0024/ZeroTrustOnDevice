"""Report measured pipeline samples without claiming physical-device provenance."""
import argparse
import json
from pathlib import Path
from benchmarks.device_report import percentile

def main():
    p=argparse.ArgumentParser()
    p.add_argument("jsonl",type=Path)
    p.add_argument("--run-id",required=True)
    a=p.parse_args()
    rows=[json.loads(x) for x in a.jsonl.read_text().splitlines() if x.strip()]
    rows=[r for r in rows if r.get("run_id")==a.run_id]
    if not rows: p.error("run not found")
    report={}
    for case in sorted({r["case"] for r in rows}):
        samples=[r for r in rows if r["case"]==case and not r["warmup"]]
        good=[r for r in samples if r["outcome"]=="ok"]
        vals=[r["elapsed_ms"] for r in good]
        report[case]={"measured":len(samples),"successful":len(good),"failed":len(samples)-len(good),
                      "p50_ms":percentile(vals,.5),"p95_ms":percentile(vals,.95),
                      "minimum_30_successful":len(good)>=30}
    print(json.dumps({"run_id":a.run_id,"execution_kind":"android_unclassified","cases":report},indent=2))
if __name__=="__main__": main()
