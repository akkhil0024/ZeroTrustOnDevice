"""Run on development host; no network required on Android.
Use an explicitly reviewed immutable Hugging Face revision.
"""
import argparse
import hashlib
import json
from pathlib import Path
import torch
from transformers import AutoModel, AutoTokenizer

def main():
    p = argparse.ArgumentParser()
    p.add_argument("--revision", required=True)
    p.add_argument("--out", type=Path, required=True)
    a = p.parse_args()
    if len(a.revision) != 40 or any(c not in "0123456789abcdef" for c in a.revision):
        p.error("immutable commit SHA required")
    name = "sentence-transformers/all-MiniLM-L6-v2"
    tok = AutoTokenizer.from_pretrained(name, revision=a.revision)
    model = AutoModel.from_pretrained(name, revision=a.revision).eval()
    class Encoder(torch.nn.Module):
        def __init__(self):
            super().__init__()
            self.model = model
        def forward(self, input_ids, attention_mask):
            h = self.model(input_ids=input_ids, attention_mask=attention_mask).last_hidden_state
            mask = attention_mask.unsqueeze(-1).to(h.dtype)
            return torch.nn.functional.normalize((h*mask).sum(1)/mask.sum(1).clamp(min=1), dim=1)
    a.out.mkdir(parents=True, exist_ok=True)
    sample = tok("synthetic reference", padding="max_length", truncation=True, max_length=64, return_tensors="pt")
    with torch.no_grad():
        torch.onnx.export(Encoder().eval(), (sample["input_ids"],sample["attention_mask"]), str(a.out/"encoder.onnx"),
                          input_names=["input_ids","attention_mask"], output_names=["embedding"], opset_version=17, dynamo=False)
    (a.out/"vocab.json").write_text(json.dumps(tok.get_vocab(),sort_keys=True))
    hashes = {n:hashlib.sha256((a.out/n).read_bytes()).hexdigest() for n in ("encoder.onnx","vocab.json")}
    (a.out/"manifest.json").write_text(json.dumps({"revision":a.revision,"sha256":hashes,"length":64,"dimension":384},indent=2))
if __name__ == "__main__":
    main()
