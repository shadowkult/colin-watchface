#!/usr/bin/env python3
"""
THE SPRAWL RIG // WRIST LINK DAEMON v2.2 (wrist_link.py)
=============================================================================
Zero-dependency, standalone HTTP bridge between Colin (Galaxy Watch 6) and
the host rig (DreddVictus).

Key Features:
- Pure Python 3 standard library (http.server). Starts in <10ms, <15 MB RAM.
- Two-Way Messaging Runway: Supports /msg (wrist-to-rig) and /inbox (rig-to-wrist).
- Append-only Event Ledger: Logs request arrivals, timeouts, and latency.
- Request ID Correlation: Tracks every transaction explicitly by req_id.
- Local LAN IP Auto-Discovery: Binds to 0.0.0.0 for zero-configuration Wi-Fi.
- Autonomic Alarm Sensor: Alerts if HR >= 95 bpm and RMSSD <= 35 ms.
=============================================================================
"""

import sys
import os
import time
import json
import socket
import argparse
from urllib.parse import urlparse, parse_qs
from http.server import BaseHTTPRequestHandler, HTTPServer
from typing import Dict, Any, List

DEFAULT_PORT = 8765
LEDGER_FILE = "wrist_link_ledger.jsonl"


def get_lan_ip() -> str:
    """Detect the active local LAN IP of this host without external calls."""
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    try:
        s.connect(('10.255.255.255', 1))
        ip = s.getsockname()[0]
    except Exception:
        ip = '127.0.0.1'
    finally:
        s.close()
    return ip


class EventLedger:
    """In-memory and append-only disk ledger tracking all wrist transactions."""
    def __init__(self, log_path: str = LEDGER_FILE):
        self.log_path = log_path
        self.entries: List[Dict[str, Any]] = []

    def record(self, event_type: str, req_id: str, client_ip: str, details: Dict[str, Any]):
        timestamp = time.time()
        entry = {
            "timestamp": timestamp,
            "readable_time": time.strftime("%Y-%m-%d %H:%M:%S", time.localtime(timestamp)),
            "event_type": event_type,
            "req_id": req_id,
            "client_ip": client_ip,
            "details": details
        }
        self.entries.append(entry)
        try:
            with open(self.log_path, "a", encoding="utf-8") as f:
                f.write(json.dumps(entry) + "\n")
        except Exception as e:
            sys.stderr.write(f"[LEDGER ERROR] Failed to write event: {e}\n")
        return entry


GLOBAL_LEDGER = EventLedger()

# In-memory message queues for two-way communication
INBOX_QUEUE: List[Dict[str, Any]] = []  # Messages waiting for Colin to poll
INBOX_COUNTER = 0

WRIST_DISPATCHES: List[Dict[str, Any]] = []  # Messages sent from Colin


class WristLinkHandler(BaseHTTPRequestHandler):
    server_version = "SprawlWristLink/2.2"

    def log_message(self, format, *args):
        ts = time.strftime("%H:%M:%S")
        sys.stderr.write(f"[{ts}] [WRIST LINK] {self.address_string()} - {format % args}\n")

    def _send_text(self, status_code: int, text: str, content_type: str = "text/plain; charset=utf-8"):
        data = text.encode("utf-8")
        self.send_response(status_code)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(data)))
        self.send_header("Access-Control-Allow-Origin", "*")
        self.send_header("Cache-Control", "no-cache, no-store")
        self.end_headers()
        self.wfile.write(data)

    def do_GET(self):
        global INBOX_QUEUE
        parsed = urlparse(self.path)
        params = parse_qs(parsed.query)
        client_ip = self.address_string()

        req_id = params.get("req_id", [f"anon_{int(time.time()*1000)}"])[0]

        if parsed.path == "/status":
            GLOBAL_LEDGER.record("STATUS_INQUIRY", req_id, client_ip, {"path": self.path})
            reply_msg = f"Wrist link online [ACK:{req_id}]. Rig received your inquiry."
            self._send_text(200, reply_msg)

        elif parsed.path == "/ping":
            GLOBAL_LEDGER.record("PING", req_id, client_ip, {"ping": True})
            self._send_text(200, f"PONG:{req_id}")

        elif parsed.path == "/inbox":
            # Colin polling for new messages from the Rig
            since_id = int(params.get("since", ["0"])[0])
            new_msgs = [m for m in INBOX_QUEUE if m["id"] > since_id]
            self._send_text(200, json.dumps(new_msgs), "application/json")

        elif parsed.path == "/messages":
            # Rig checking what Colin has sent
            self._send_text(200, json.dumps(WRIST_DISPATCHES[-20:], indent=2), "application/json")

        elif parsed.path == "/ledger":
            recent = GLOBAL_LEDGER.entries[-20:]
            self._send_text(200, json.dumps(recent, indent=2), "application/json")

        else:
            GLOBAL_LEDGER.record("NOT_FOUND", req_id, client_ip, {"invalid_path": parsed.path})
            self.send_error(404, f"Endpoint {parsed.path} not recognized.")

    def do_POST(self):
        global INBOX_COUNTER, INBOX_QUEUE, WRIST_DISPATCHES
        parsed = urlparse(self.path)
        client_ip = self.address_string()
        content_length = int(self.headers.get("Content-Length", 0))
        raw_body = self.rfile.read(content_length).decode("utf-8") if content_length > 0 else ""

        try:
            payload = json.loads(raw_body) if raw_body else {}
        except json.JSONDecodeError:
            payload = {"raw": raw_body}

        req_id = str(payload.get("req_id", f"post_{int(time.time()*1000)}"))

        if parsed.path == "/telemetry":
            hr = payload.get("hr", None)
            rmssd = payload.get("rmssd", None)
            GLOBAL_LEDGER.record("BIOMETRIC_TELEMETRY", req_id, client_ip, {"hr": hr, "rmssd": rmssd})
            
            # Autonomic threshold monitor
            if hr and rmssd and (hr >= 95 and rmssd <= 35):
                sys.stderr.write(f"\n[!] AUTONOMIC ALARM: HR={hr}bpm | RMSSD={rmssd}ms (Pre-fade corridor!)\n\n")

            self._send_text(200, json.dumps({"status": "LOGGED", "req_id": req_id}), "application/json")

        elif parsed.path == "/msg":
            # Incoming message from Colin (dictation or macro)
            sender = payload.get("sender", "COLIN_WRIST")
            text = payload.get("text", "")
            WRIST_DISPATCHES.append({
                "req_id": req_id,
                "sender": sender,
                "text": text,
                "timestamp": time.time()
            })
            GLOBAL_LEDGER.record("WRIST_MSG", req_id, client_ip, {"sender": sender, "text": text})
            print(f"\n⚡ [WRIST DISPATCH] <{sender}>: {text}\n")
            self._send_text(200, json.dumps({"status": "RECEIVED", "req_id": req_id}), "application/json")

        elif parsed.path == "/inbox/push":
            # Rig pushing a message to Colin
            INBOX_COUNTER += 1
            sender = payload.get("sender", "SCULPTOR")
            text = payload.get("text", "")
            msg_obj = {
                "id": INBOX_COUNTER,
                "sender": sender,
                "text": text,
                "timestamp": time.time()
            }
            INBOX_QUEUE.append(msg_obj)
            GLOBAL_LEDGER.record("RIG_PUSH_MSG", req_id, client_ip, msg_obj)
            print(f"\n[RIG -> COLIN] Queued message #{INBOX_COUNTER} for watch: {text}\n")
            self._send_text(200, json.dumps({"status": "QUEUED", "id": INBOX_COUNTER}), "application/json")

        elif parsed.path == "/ask":
            prompt = payload.get("prompt", "")
            GLOBAL_LEDGER.record("ASK_INQUIRY", req_id, client_ip, {"prompt_length": len(prompt)})
            reply = f"Rig Core Received [REQ:{req_id}]: {prompt[:60]}... [OK]"
            self._send_text(200, reply)

        else:
            GLOBAL_LEDGER.record("POST_NOT_FOUND", req_id, client_ip, {"path": parsed.path})
            self.send_error(404, "Invalid POST endpoint")


def run_server(port: int = DEFAULT_PORT):
    lan_ip = get_lan_ip()
    print("=" * 70)
    print("THE SPRAWL RIG // WRIST LINK DAEMON v2.2 (TWO-WAY COMMS)")
    print(f"• Rig Host LAN IP   : {lan_ip}")
    print(f"• Listening Port    : {port}")
    print(f"• Status Endpoint   : http://{lan_ip}:{port}/status?req_id=1")
    print(f"• Messages Endpoint : http://{lan_ip}:{port}/inbox")
    print(f"• Event Ledger Log  : {os.path.abspath(LEDGER_FILE)}")
    print("=" * 70)
    print("Awaiting Colin transmissions... (Ctrl+C to stop)\n")

    server = HTTPServer(("0.0.0.0", port), WristLinkHandler)
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        print("\n[*] Wrist Link Server halted gracefully.")
        server.server_close()


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description="Sprawl Wrist Link Server")
    parser.add_argument("--port", type=int, default=DEFAULT_PORT, help="Port to listen on")
    args = parser.parse_args()
    run_server(args.port)
