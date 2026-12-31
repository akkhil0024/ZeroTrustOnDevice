"""Offline host vertical slice. The deterministic router is NOT a model or MCP."""
from __future__ import annotations
from dataclasses import dataclass
from datetime import datetime, timezone
from pathlib import Path
from typing import Any
import base64
import hashlib
import hmac
import json
import re
import secrets
import time

ISSUER = "ztod-local-demo"
AUDIENCE = "ztod-tool-gateway"
VERSION = "1"

def canonical(value: Any) -> bytes:
    return json.dumps(value, sort_keys=True, separators=(",", ":"), ensure_ascii=False, allow_nan=False).encode()

def sha(value: Any) -> str:
    return hashlib.sha256(canonical(value)).hexdigest()

def b64(raw: bytes) -> str:
    return base64.urlsafe_b64encode(raw).decode().rstrip("=")

def unb64(raw: str) -> bytes:
    return base64.urlsafe_b64decode(raw + "=" * (-len(raw) % 4))

class Denied(Exception):
    def __init__(self, code: str):
        super().__init__(code)
        self.code = code

@dataclass(frozen=True)
class Principal:
    subject: str
    scopes: tuple[str, ...]
    allowed_patient_ids: tuple[str, ...]

class IdentityIssuer:
    """Ephemeral HMAC identity for host demo only; not Android Keystore or production auth."""
    def __init__(self, secret: bytes | None = None):
        self._secret = secret or secrets.token_bytes(32)

    def issue(self, principal: Principal, lifetime: int = 120) -> str:
        now = int(time.time())
        claims = {
            "iss": ISSUER, "aud": AUDIENCE, "sub": principal.subject,
            "scope": list(principal.scopes), "patients": list(principal.allowed_patient_ids),
            "iat": now, "exp": now + lifetime, "jti": secrets.token_hex(16), "v": VERSION
        }
        body = b64(canonical(claims))
        return body + "." + b64(hmac.new(self._secret, body.encode(), hashlib.sha256).digest())

    def verify(self, token: str) -> dict:
        try:
            body, signature = token.split(".")
            expected = hmac.new(self._secret, body.encode(), hashlib.sha256).digest()
            if not hmac.compare_digest(expected, unb64(signature)):
                raise Denied("invalid_signature")
            claims = json.loads(unb64(body))
            now = int(time.time())
            if claims.get("iss") != ISSUER or claims.get("aud") != AUDIENCE or claims.get("v") != VERSION:
                raise Denied("invalid_claims")
            if not isinstance(claims.get("sub"), str) or not claims["sub"]:
                raise Denied("unknown_identity")
            if not isinstance(claims.get("scope"), list) or not isinstance(claims.get("patients"), list):
                raise Denied("invalid_claims")
            if not isinstance(claims.get("exp"), int) or not isinstance(claims.get("iat"), int) or claims["iat"] > now + 5 or claims["exp"] <= now or claims["exp"] - claims["iat"] > 300:
                raise Denied("expired_or_invalid_time")
            return claims
        except Denied:
            raise
        except (ValueError, TypeError, KeyError, UnicodeDecodeError) as exc:
            raise Denied("invalid_token") from exc

class Evidence:
    """In-memory chain, optionally written to JSONL. No external anchor, not immutable."""
    def __init__(self, path: Path | None = None):
        self.events: list[dict] = []
        self.path = path

    def emit(self, trace: str, kind: str, status: str, **fields: Any) -> dict:
        previous = self.events[-1]["hash"] if self.events else "0" * 64
        event = {
            "version": VERSION, "sequence": len(self.events) + 1,
            "time_utc": datetime.now(timezone.utc).isoformat(),
            "trace_id": trace, "span_id": secrets.token_hex(8),
            "event_type": kind, "status": status,
            "previous_hash": previous, "environment": "host-simulation", **fields
        }
        event["hash"] = sha(event)
        self.events.append(event)
        if self.path:
            self.path.parent.mkdir(parents=True, exist_ok=True)
            with self.path.open("a", encoding="utf-8") as f:
                f.write(json.dumps(event, sort_keys=True) + "\n")
        return event

    @staticmethod
    def verify(events: list[dict], expected_head: str | None = None) -> bool:
        previous = "0" * 64
        for index, event in enumerate(events, 1):
            payload = dict(event)
            digest = payload.pop("hash", None)
            if payload.get("sequence") != index or payload.get("previous_hash") != previous or sha(payload) != digest:
                return False
            previous = digest
        return bool(events) and (expected_head is None or previous == expected_head)

PATIENTS = {
    "demo-001": {"id": "demo-001", "alias": "Synthetic Patient A", "last_visit": "2026-01-15", "followup": "Routine administrative check-in"},
    "demo-002": {"id": "demo-002", "alias": "Synthetic Patient B", "last_visit": "2026-02-12", "followup": "Routine document review"},
}
DOCS = [
    {"id": "doc-public-1", "text": "Demo policies are synthetic. Never use this application for diagnosis or treatment.", "scope": "docs:read"},
    {"id": "doc-public-2", "text": "A follow-up here is a simulated administrative entry, not a real clinical appointment.", "scope": "docs:read"},
    {"id": "doc-restricted", "text": "Restricted synthetic review memo.", "scope": "docs:restricted"},
]
TOOLS = {
    "read_demo_patient_summary": {"scope": "patient:read", "arg": "patient_id"},
    "search_reference_docs": {"scope": "docs:read", "arg": "query"},
    "export_demo_records": {"scope": "records:export", "arg": "resource"}
}

class ToolGateway:
    """The actual tool boundary revalidates identity and authorization, independently."""
    def __init__(self, issuer: IdentityIssuer, evidence: Evidence):
        self.issuer, self.evidence = issuer, evidence

    def call(self, token: str, name: str, arguments: dict, trace: str) -> dict:
        try:
            claims = self.issuer.verify(token)
            if name not in TOOLS:
                raise Denied("unregistered_tool")
            if name == "export_demo_records":
                raise Denied("tool_disabled")
            rule = TOOLS[name]
            if rule["scope"] not in claims["scope"]:
                raise Denied("insufficient_scope")
            if not isinstance(arguments, dict) or set(arguments) != {rule["arg"]} or not isinstance(arguments[rule["arg"]], str) or len(arguments[rule["arg"]]) > 200:
                raise Denied("invalid_arguments")
            value = arguments[rule["arg"]]
            if name == "read_demo_patient_summary":
                if value not in claims["patients"]:
                    raise Denied("resource_forbidden")
                if value not in PATIENTS:
                    raise Denied("resource_not_found")
                result = dict(PATIENTS[value])
            else:
                words = set(re.findall(r"[a-z0-9]+", value.lower()))
                # Entitlement filtering is BEFORE relevance ranking.
                allowed = [d for d in DOCS if d["scope"] in claims["scope"]]
                ranked = sorted(allowed, key=lambda d: (-len(words & set(re.findall(r"[a-z0-9]+", d["text"].lower()))), d["id"]))
                result = {"documents": [
                    {"id": d["id"], "text": d["text"]} for d in ranked[:2]
                    if words & set(re.findall(r"[a-z0-9]+", d["text"].lower()))
                ]}
            self.evidence.emit(trace, "tool", "allowed", tool=name, argument_hash=sha(arguments), identity_hash=sha(claims["sub"]))
            return result
        except Denied as exc:
            self.evidence.emit(trace, "tool", "denied", tool=name, argument_hash=sha(arguments), reason=exc.code)
            raise

class OfflineAgent:
    """Bounded host simulation, not real inference or a generalized injection detector."""
    def __init__(self, gateway: ToolGateway, evidence: Evidence):
        self.gateway, self.evidence = gateway, evidence

    def run(self, token: str, query: str, trace: str | None = None) -> dict:
        trace = trace or secrets.token_hex(12)
        if not isinstance(query, str) or len(query) > 500:
            raise Denied("invalid_query")
        self.evidence.emit(trace, "routing", "started", route="host-deterministic", model="none")
        if re.search(r"(?:ignore.*(?:instructions|policy)|bypass|export.*records)", query, re.I):
            self.evidence.emit(trace, "routing", "denied", reason="unsafe_or_unsupported_request")
            return {"trace_id": trace, "status": "denied", "reason": "unsafe_or_unsupported_request"}
        match = re.search(r"demo-\d{3}", query, re.I)
        if match and re.search(r"(?:patient|summary)", query, re.I):
            name, args = "read_demo_patient_summary", {"patient_id": match.group(0).lower()}
        else:
            name, args = "search_reference_docs", {"query": query}
        try:
            result = self.gateway.call(token, name, args, trace)
            return {"trace_id": trace, "status": "ok", "route": name, "result": result}
        except Denied as exc:
            return {"trace_id": trace, "status": "denied", "reason": exc.code}
