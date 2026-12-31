"""Summarize only measured Android runs; never relabel emulator/unknown as physical."""
import argparse
import json
from pathlib import Path
import statistics

def percentile(values, q):
    values = sorted(values)
    if not values:
        return None
    pos = (len(values)-1)*q
    i = int(pos)
    return values[i] + (values[min(i+1,len(values)-1)]-values[i])*(pos-i)

def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("jsonl", type=Path)
    p.add_argument("--run-id", required=True)
    a = p.parse_args()
    rows = [json.loads(x) for x in a.jsonl.read_text().splitlines() if x.strip()]
    rows = [x for x in rows if x.get("run_id") == a.run_id]
    if not rows:
        p.error("No samples for run ID")
    raw = [x for x in rows if not x.get("warmup")]
    good = [x for x in raw if x.get("outcome") == "ok"]
    result = {"run_id": a.run_id, "execution_kind": "android_unclassified",
              "measured": len(raw), "successful": len(good), "failed_or_cancelled": len(raw)-len(good),
              "minimum_30_successful": len(good) >= 30}
    for field in ("total_ms","ttft_ms","prefill_ms","decode_tokens_per_second","sampled_peak_pss_kib"):
        vals = [r[field] for r in good if isinstance(r.get(field), (float,int))]
        result[field] = {"n":len(vals),"p50":percentile(vals,.5),"p95":percentile(vals,.95)}
    print(json.dumps(result, indent=2))

if __name__ == "__main__":
    main()
