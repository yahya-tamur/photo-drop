#!/usr/bin/env python3
"""A tiny stand-in for the parts of the GitHub API the app uses, for emulator tests.

    python3 tools/mock_github.py OUT_DIR [--port 8765] [--token test-token]

In a debug build, open the app's settings and set:
    Repository     test/inbox
    Access token   test-token
    API URL        http://10.0.2.2:8765     (the emulator's address for this computer)

Uploaded assets are written to OUT_DIR; every request is logged to stdout.
"""

import argparse
import itertools
import json
import os
import re
import sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse

RELEASE_ID = 1
ids = itertools.count(100)
assets = {}  # id -> name


def make_handler(out_dir, token):
    class H(BaseHTTPRequestHandler):
        def _send(self, code, body=None):
            data = json.dumps(body).encode() if body is not None else b""
            self.send_response(code)
            if data:
                self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(data)))
            self.end_headers()
            self.wfile.write(data)

        def _authorized(self):
            if self.headers.get("Authorization") != f"Bearer {token}":
                self._send(401, {"message": "Bad credentials"})
                return False
            return True

        def do_GET(self):
            if not self._authorized():
                return
            if re.fullmatch(r"/repos/[^/]+/[^/]+/releases/tags/[^/]+", urlparse(self.path).path):
                return self._send(200, {"id": RELEASE_ID, "tag_name": "inbox"})
            self._send(404, {"message": "Not Found"})

        def do_POST(self):
            if not self._authorized():
                return
            u = urlparse(self.path)
            if not re.fullmatch(rf"/repos/[^/]+/[^/]+/releases/{RELEASE_ID}/assets", u.path):
                return self._send(404, {"message": "Not Found"})
            name = parse_qs(u.query).get("name", [""])[0]
            body = self.rfile.read(int(self.headers.get("Content-Length", 0)))
            if not re.fullmatch(r"[0-9a-f]{16}\.(jpg|pending)", name):
                return self._send(422, {"message": f"unexpected asset name {name!r}"})
            asset_id = next(ids)
            assets[asset_id] = name
            with open(os.path.join(out_dir, name), "wb") as f:
                f.write(body)
            self._send(201, {"id": asset_id, "name": name, "size": len(body), "state": "uploaded",
                             "content_type": self.headers.get("Content-Type")})

        def do_DELETE(self):
            if not self._authorized():
                return
            m = re.fullmatch(r"/repos/[^/]+/[^/]+/releases/assets/(\d+)", urlparse(self.path).path)
            if not m or int(m.group(1)) not in assets:
                return self._send(404, {"message": "Not Found"})
            name = assets.pop(int(m.group(1)))
            try:
                os.remove(os.path.join(out_dir, name))
            except FileNotFoundError:
                pass
            self._send(204)

        def log_message(self, fmt, *args):
            print(f"{self.command} {self.path} -> {args[1] if len(args) > 1 else ''}", flush=True)

    return H


def main():
    p = argparse.ArgumentParser()
    p.add_argument("out_dir")
    p.add_argument("--port", type=int, default=8765)
    p.add_argument("--token", default="test-token")
    a = p.parse_args()
    os.makedirs(a.out_dir, exist_ok=True)
    print(f"mock GitHub API on :{a.port}, writing to {a.out_dir}", flush=True)
    ThreadingHTTPServer(("127.0.0.1", a.port), make_handler(a.out_dir, a.token)).serve_forever()


if __name__ == "__main__":
    sys.exit(main())
