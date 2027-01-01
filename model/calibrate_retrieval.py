"""Input JSON: {"fit":[{"score":0.5,"relevant":true},...],"holdout":[...]}.
Scores must be measured with the deployed encoder/tokenizer and authorized corpus.
"""
import argparse
import hashlib
import json
import math
from pathlib import Path

def metrics(rows, threshold):
    accepted = [r for r in rows if r["score"] >= threshold]
    tp = sum(r["relevant"] for r in accepted)
    positives = sum(r["relevant"] for r in rows)
    return {"accepted":len(accepted),"precision":tp/len(accepted) if accepted else 0,
            "recall":tp/positives if positives else 0,"coverage":len(accepted)/len(rows)}

def main():
    p=argparse.ArgumentParser()
    p.add_argument("scores",type=Path)
    p.add_argument("bundle",type=Path)
    a=p.parse_args()
    data=json.loads(a.scores.read_text())
    for split in ("fit","holdout"):
        rows=data[split]
        if len(rows)<30 or {r["relevant"] for r in rows}!={True,False}:
            p.error("each split needs at least 30 labeled observations and both classes")
        if any(type(r["relevant"]) is not bool or not math.isfinite(r["score"]) or not -1<=r["score"]<=1 for r in rows):
            p.error("invalid observation")
    candidates=[]
    for t in sorted({r["score"] for r in data["fit"]}):
        m=metrics(data["fit"],t)
        if m["precision"]>=0.95 and m["accepted"]>=10:
            candidates.append((m["recall"],t))
    if not candidates: p.error("no qualifying threshold")
    _,t=max(candidates)
    hold=metrics(data["holdout"],t)
    if hold["precision"]<0.95 or hold["accepted"]<10: p.error("holdout gate failed")
    result={"threshold":t,"manifest_sha256":hashlib.sha256((a.bundle/"manifest.json").read_bytes()).hexdigest(),
            "dataset_sha256":hashlib.sha256(a.scores.read_bytes()).hexdigest(),"fit":metrics(data["fit"],t),"holdout":hold}
    (a.bundle/"calibration.json").write_text(json.dumps(result,indent=2))
if __name__=="__main__": main()
