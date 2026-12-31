"""Host-only demonstration runner."""
import argparse
import json
from pathlib import Path
from .core import Evidence, IdentityIssuer, OfflineAgent, Principal, ToolGateway

def main():
    parser = argparse.ArgumentParser(description="Deterministic host demo; not device inference")
    parser.add_argument("query", nargs="?", default="Summarize synthetic demo policies")
    parser.add_argument("--evidence", type=Path, default=None)
    args = parser.parse_args()
    issuer = IdentityIssuer()
    evidence = Evidence(args.evidence)
    token = issuer.issue(Principal("demo-speaker", ("docs:read", "patient:read"), ("demo-001",)))
    result = OfflineAgent(ToolGateway(issuer, evidence), evidence).run(token, args.query)
    print(json.dumps({"result": result, "evidence": evidence.events,
                      "evidence_valid": Evidence.verify(evidence.events)}, indent=2))

if __name__ == "__main__":
    main()
