#!/usr/bin/env python3
"""
Proposal §3.4 — Deterministic WAN Fault-Injection Proxy for Controlled Experiments.

Sits between DER Server and Central DHIS2 without touching loopback/LAN.
Control endpoint: POST /_fault/mode  {"mode": "normal" | "wan_down" | "lost_ack"}
- normal:   forwards all requests and returns Central's response.
- wan_down: immediately refuses/drops upstream requests (503) while LAN stays UP.
- lost_ack: forwards POST to Central DHIS2 so Central commits the write, then
            abruptly closes the socket without returning an HTTP response to DER
            (triggering Proposal §2.5 / §3.3 UNKNOWN_OUTCOME identity probing).
"""
import http.server
import json
import os
import socketserver
import urllib.request
import urllib.error

TARGET = os.environ.get("DHIS2_CENTRAL_TARGET", "http://localhost:8080").rstrip("/")
PORT = int(os.environ.get("WAN_PROXY_PORT", "18080"))
STATE = {"mode": "normal", "requests": 0, "dropped_acks": 0}


class WanFaultHandler(http.server.BaseHTTPRequestHandler):
    def _handle(self, method: str):
        if self.path == "/_fault/mode" and method == "POST":
            length = int(self.headers.get("Content-Length", "0"))
            body = json.loads(self.rfile.read(length) or b"{}")
            STATE["mode"] = body.get("mode", "normal")
            self.send_response(200)
            self.send_header("Content-Type", "application/json")
            self.end_headers()
            self.wfile.write(json.dumps(STATE).encode())
            return

        if self.path == "/_fault/status":
            self.send_response(200)
            self.send_header("Content-Type", "application/json")
            self.end_headers()
            self.wfile.write(json.dumps(STATE).encode())
            return

        STATE["requests"] += 1
        mode = STATE["mode"]
        if mode == "wan_down":
            self.send_response(503)
            self.send_header("Content-Type", "application/json")
            self.end_headers()
            self.wfile.write(b'{"status":"ERROR","message":"simulated WAN outage"}')
            return

        length = int(self.headers.get("Content-Length", "0"))
        payload = self.rfile.read(length) if length > 0 else None
        req = urllib.request.Request(TARGET + self.path, data=payload, method=method)
        for k in ("Authorization", "Content-Type", "Accept"):
            if self.headers.get(k):
                req.add_header(k, self.headers.get(k))

        try:
            with urllib.request.urlopen(req, timeout=15) as resp:
                resp_body = resp.read()
                if mode == "lost_ack" and method == "POST":
                    STATE["dropped_acks"] += 1
                    # Central accepted the write; drop TCP socket before ACK returns!
                    self.connection.close()
                    return
                self.send_response(resp.status)
                self.send_header("Content-Type", resp.headers.get("Content-Type", "application/json"))
                self.end_headers()
                self.wfile.write(resp_body)
        except urllib.error.HTTPError as err:
            self.send_response(err.code)
            self.send_header("Content-Type", "application/json")
            self.end_headers()
            self.wfile.write(err.read())
        except Exception as exc:
            self.send_response(502)
            self.end_headers()
            self.wfile.write(str(exc).encode())

    def do_GET(self): self._handle("GET")
    def do_POST(self): self._handle("POST")
    def do_PUT(self): self._handle("PUT")
    def do_DELETE(self): self._handle("DELETE")
    def log_message(self, fmt, *args): pass


if __name__ == "__main__":
    with socketserver.ThreadingTCPServer(("127.0.0.1", PORT), WanFaultHandler) as httpd:
        print(f"WAN fault proxy listening on 127.0.0.1:{PORT} -> {TARGET}", flush=True)
        httpd.serve_forever()
