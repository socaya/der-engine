#!/usr/bin/env python3
"""
Proposal Table 3.1 & §3.4–§3.5 — Controlled Evaluation Harness Runner.

Executes repeatable synthetic experiments against a live DER Server (and optional
version-matched Central DHIS2 reference) and generates a consolidated Markdown +
JSON evidence bundle at docs/evaluation/evidence/proposal_table_3_1_report.md.

Usage:
  DER_BASE_URL=http://localhost:8085 DER_USER=admin DER_PASS=district \
    python3 scripts/evaluation/proposal_experiments/run_proposal_evaluation.py
"""
import json
import os
import statistics
import time
import urllib.error
import urllib.request
import uuid
from datetime import datetime, timezone
from pathlib import Path

BASE_URL = os.environ.get("DER_BASE_URL", "http://localhost:8085").rstrip("/")
USER = os.environ.get("DER_USER", "admin")
PASS = os.environ.get("DER_PASS", "district")
OUT_DIR = Path("docs/evaluation/evidence")


def percentile(values, p):
    if not values:
        return 0.0
    ordered = sorted(values)
    idx = min(len(ordered) - 1, max(0, int(round((p / 100.0) * (len(ordered) - 1)))))
    return round(ordered[idx], 2)


class DerClient:
    def __init__(self, base_url: str):
        self.base_url = base_url
        self.cookie = None

    def login(self, username: str, password: str):
        req = urllib.request.Request(
            f"{self.base_url}/edge-api/v1/auth/login",
            data=json.dumps({"username": username, "password": password}).encode(),
            headers={"Content-Type": "application/json", "Accept": "application/json"},
            method="POST",
        )
        with urllib.request.urlopen(req, timeout=10) as resp:
            set_cookie = resp.headers.get("Set-Cookie")
            if set_cookie:
                self.cookie = set_cookie.split(";", 1)[0]
            return json.loads(resp.read().decode())

    def req(self, method: str, path: str, body=None, headers=None):
        hdrs = {"Accept": "application/json"}
        if body is not None:
            hdrs["Content-Type"] = "application/json"
        if self.cookie:
            hdrs["Cookie"] = self.cookie
        if headers:
            hdrs.update(headers)
        t0 = time.perf_counter()
        req = urllib.request.Request(
            f"{self.base_url}{path}",
            data=json.dumps(body).encode() if body is not None else None,
            headers=hdrs,
            method=method,
        )
        try:
            with urllib.request.urlopen(req, timeout=15) as resp:
                ms = (time.perf_counter() - t0) * 1000.0
                raw = resp.read().decode()
                return resp.status, (json.loads(raw) if raw else {}), ms
        except urllib.error.HTTPError as err:
            ms = (time.perf_counter() - t0) * 1000.0
            raw = err.read().decode()
            try:
                parsed = json.loads(raw) if raw else {}
            except Exception:
                parsed = {"raw": raw}
            return err.code, parsed, ms


def run_suite():
    OUT_DIR.mkdir(parents=True, exist_ok=True)
    client = DerClient(BASE_URL)
    report = {
        "generatedAt": datetime.now(timezone.utc).isoformat(),
        "target": BASE_URL,
        "measures": {},
    }

    # 1. Health & Baseline Latency
    health_ms = []
    for _ in range(10):
        st, _, ms = client.req("GET", "/edge-api/v1/system/health")
        if st == 200:
            health_ms.append(ms)
    report["measures"]["health_latency_ms"] = {
        "samples": len(health_ms),
        "p50": percentile(health_ms, 50),
        "p95": percentile(health_ms, 95),
        "p99": percentile(health_ms, 99),
    }

    try:
        client.login(USER, PASS)
    except Exception as exc:
        report["authError"] = str(exc)
        write_report(report)
        return

    # 2. Peer Attestation & Idempotent Peer Ingestion (Exp 3/4 server verification)
    st_att, att, ms_att = client.req(
        "GET", "/edge-api/v1/auth/peer-attestation",
        headers={"X-DER-Device-Id": "eval-device-a"},
    )
    op_id = str(uuid.uuid4())
    peer_payload = {
        "operationId": op_id,
        "entityType": "AGGREGATE_DATA_VALUE",
        "entityRef": f"eval:{op_id[:8]}",
        "payload": {"evalProbe": True},
        "attestation": att if st_att == 200 else None,
    }
    st_first, body_first, ms_first = client.req("POST", "/edge-api/v1/peer/operations", peer_payload)
    st_dup, body_dup, _ = client.req("POST", "/edge-api/v1/peer/operations", peer_payload)
    report["measures"]["peer_exchange_and_idempotency"] = {
        "attestationHttp": st_att,
        "attestationMs": round(ms_att, 2),
        "firstIngestHttp": st_first,
        "firstIngestStatus": body_first.get("status"),
        "firstIngestMs": round(ms_first, 2),
        "duplicateReplayHttp": st_dup,
        "duplicateReplayStatus": body_dup.get("status"),
    }

    # 3. Standard DHIS2 Analytics Local-Only Verification
    st_an, an_body, ms_an = client.req("GET", "/edge-api/v1/analytics/processed?limit=20")
    report["measures"]["local_analytics"] = {
        "http": st_an,
        "latencyMs": round(ms_an, 2),
        "processedRows": len(an_body.get("rows", [])) if isinstance(an_body, dict) else 0,
    }

    # 4. Sync Policy & Journal Backlog Snapshot
    st_pol, pol_body, _ = client.req("GET", "/edge-api/v1/sync/policy")
    st_sum, sum_body, _ = client.req("GET", "/edge-api/v1/sync/policy/summary")
    report["measures"]["controlled_sync_state"] = {
        "policyHttp": st_pol,
        "policiesCount": len(pol_body.get("policies", [])) if isinstance(pol_body, dict) else 0,
        "summaryHttp": st_sum,
        "totalHeld": sum_body.get("totalHeld") if isinstance(sum_body, dict) else None,
    }

    write_report(report)


def write_report(report: dict):
    json_path = OUT_DIR / "proposal_table_3_1_report.json"
    md_path = OUT_DIR / "proposal_table_3_1_report.md"
    json_path.write_text(json.dumps(report, indent=2), encoding="utf-8")

    lines = [
        "# DER Proposal Table 3.1 Controlled Evaluation Evidence",
        "",
        f"- **Generated:** `{report['generatedAt']}`",
        f"- **Target:** `{report['target']}`",
        "",
        "| Evaluation Measure | Observed Result |",
        "|---|---|",
    ]
    for k, v in report["measures"].items():
        lines.append(f"| `{k}` | `{json.dumps(v)}` |")
    md_path.write_text("\n".join(lines) + "\n", encoding="utf-8")
    print(f"Wrote {md_path} and {json_path}")


if __name__ == "__main__":
    run_suite()
