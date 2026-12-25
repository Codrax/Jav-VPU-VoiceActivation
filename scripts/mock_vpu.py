#!/usr/bin/env python3
"""Stand-in for the VPU: prints the events the voice-activation module sends.

    python3 scripts/mock_vpu.py [--port 7710] [--extend-ms 0]

With --extend-ms N, it answers every wake by asking the module to extend the session by N ms
(what the AI brain will do while it is still thinking or speaking).
"""
import argparse, json, threading, urllib.request
from datetime import datetime
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

ap = argparse.ArgumentParser()
ap.add_argument("--port", type=int, default=7710)
ap.add_argument("--extend-ms", type=int, default=0)
args = ap.parse_args()

def extend(control_url, ms):
    req = urllib.request.Request(f"{control_url}/session/extend?ms={ms}", method="POST")
    try:
        with urllib.request.urlopen(req, timeout=2) as r:
            print(f"    ↳ extend {ms} ms → {r.status}")
    except Exception as e:
        print(f"    ↳ extend failed: {e}")

class Handler(BaseHTTPRequestHandler):
    def do_POST(self):
        body = self.rfile.read(int(self.headers.get("Content-Length", 0)))
        try:
            ev = json.loads(body)
        except ValueError:
            ev = {"raw": body.decode(errors="replace")}
        t = datetime.now().strftime("%H:%M:%S.%f")[:-3]
        extra = {k: v for k, v in ev.items() if k not in ("event", "sessionId", "deviceId", "timestamp", "state")}
        print(f"{t}  {ev.get('event', '?'):<14} session={ev.get('sessionId')} state={ev.get('state')} {json.dumps(extra)}", flush=True)
        self.send_response(204)
        self.end_headers()
        if ev.get("event") == "wake" and args.extend_ms and ev.get("controlUrl"):
            threading.Thread(target=extend, args=(ev["controlUrl"], args.extend_ms), daemon=True).start()

    def log_message(self, *a):
        pass

print(f"Mock VPU listening on http://127.0.0.1:{args.port}/vpu/events")
ThreadingHTTPServer(("127.0.0.1", args.port), Handler).serve_forever()
