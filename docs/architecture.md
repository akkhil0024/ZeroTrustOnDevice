# Reference architecture and trust boundary

```mermaid
flowchart LR
  U[Host demo CLI] --> R[Deterministic bounded router]
  R --> G[Independent tool gateway]
  I[Ephemeral identity issuer] --> G
  G --> P[Fail-closed scope and resource policy]
  P --> D[(Synthetic patient records)]
  P --> C[(Permission-filtered documents)]
  R --> E[Hash-chained event record]
  G --> E
  X[Android / ExecuTorch / MCP] -. NOT IMPLEMENTED .-> R
```

This is a **host simulation**, not PyTorch inference, an Android app, an MCP protocol server, an immutable log, or device attestation. The tool boundary checks demo-token signature, issuer, audience, subject, expiry, scope, resource and exact arguments. Export is disabled. All data is fictional. There are no write effects or approval/replay flows.

Threats covered by tests: credential modification, expiry, missing scope, cross-record access, unknown tool, extra arguments, sample prompt injection and log mutation. Limitations: compromising the host process exposes its ephemeral HMAC key; there is no Android Keystore, external evidence anchor or network-packet egress verification; keyword denials do not generalize to arbitrary prompt injections.
