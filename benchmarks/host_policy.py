"""Host policy + tool timing; never substitute for device inference measurements."""
import json
import time
from zerotrust.core import Evidence, IdentityIssuer, Principal, ToolGateway

def percentile(samples, p):
    ordered = sorted(samples)
    index = (len(ordered) - 1) * p
    low = int(index)
    high = min(low + 1, len(ordered) - 1)
    return ordered[low] + (ordered[high] - ordered[low]) * (index - low)

def main():
    issuer, evidence = IdentityIssuer(), Evidence()
    gateway = ToolGateway(issuer, evidence)
    token = issuer.issue(Principal("demo", ("patient:read",), ("demo-001",)))
    samples = []
    for _ in range(100):
        start = time.perf_counter_ns()
        gateway.call(token, "read_demo_patient_summary", {"patient_id": "demo-001"}, "benchmark")
        samples.append((time.perf_counter_ns() - start) / 1_000_000)
    print(json.dumps({"kind": "host_policy_plus_tool_only", "samples": len(samples),
                      "p50_ms": percentile(samples, .5), "p95_ms": percentile(samples, .95),
                      "device_inference": "NOT_RUN"}, indent=2))

if __name__ == "__main__":
    main()
