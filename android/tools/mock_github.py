#!/usr/bin/env python3
"""A tiny stand-in for the parts of the GitHub API the app and the plugin use, for tests.

    python3 tools/mock_github.py OUT_DIR [--port 8765] [--token test-token] [--read-only-token T]

In a debug build, open the app's settings and set:
    Repository     test/inbox
    Access token   test-token
    API URL        http://10.0.2.2:8765     (the emulator's address for this computer)

For the plugin, point it here with PHOTO_DROP_API=http://127.0.0.1:8765.

Uploaded assets are written to OUT_DIR; every request is logged to stdout. Listing supports
ETag / If-None-Match (304), and downloads redirect to an unauthenticated URL as GitHub's do.
--read-only-token adds a token that can read but gets 403 when it tries to change anything.
"""

import argparse
import hashlib
import itertools
import json
import os
import re
import sys
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse

RELEASE_ID = 1
ids = itertools.count(100)
assets = {}  # id -> {"name", "size", "digest", "created_at"}
lock = threading.Lock()


def asset_json(asset_id):
    a = assets[asset_id]
    return {"id": asset_id, "name": a["name"], "size": a["size"], "state": "uploaded",
            "digest": a["digest"], "created_at": a["created_at"], "content_type": "image/jpeg"}


def make_handler(out_dir, token, read_only_token=None):
    class H(BaseHTTPRequestHandler):
        def _send(self, code, body=None):
            data = json.dumps(body).encode() if body is not None else b""
            self.send_response(code)
            if data:
                self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(data)))
            self.end_headers()
            self.wfile.write(data)

        def _authorized(self, write=False):
            auth = self.headers.get("Authorization")
            if auth == f"Bearer {token}":
                return True
            if read_only_token and auth == f"Bearer {read_only_token}":
                if not write:
                    return True
                self._send(403, {"message": "Resource not accessible by personal access token"})
                return False
            self._send(401, {"message": "Bad credentials"})
            return False

        def do_GET(self):
            path = urlparse(self.path).path
            m = re.fullmatch(r"/download/(\d+)", path)
            if m:  # the pre-signed storage URL: no Authorization allowed, like GitHub's
                if self.headers.get("Authorization"):
                    return self._send(400, {"message": "Only one auth mechanism allowed"})
                with lock:
                    a = assets.get(int(m.group(1)))
                if not a:
                    return self._send(404, {"message": "Not Found"})
                with open(os.path.join(out_dir, a["name"]), "rb") as f:
                    data = f.read()
                self.send_response(200)
                self.send_header("Content-Type", "application/octet-stream")
                self.send_header("Content-Length", str(len(data)))
                self.end_headers()
                self.wfile.write(data)
                return
            if not self._authorized():
                return
            m = re.fullmatch(r"/repos/([^/]+/[^/]+)", path)
            if m:
                return self._send(200, {"full_name": m.group(1), "private": True})
            if re.fullmatch(r"/repos/[^/]+/[^/]+/releases/tags/[^/]+", path):
                return self._send(200, {"id": RELEASE_ID, "tag_name": "inbox"})
            if re.fullmatch(rf"/repos/[^/]+/[^/]+/releases/{RELEASE_ID}/assets", path):
                page = int(parse_qs(urlparse(self.path).query).get("page", ["1"])[0])
                with lock:
                    listing = [asset_json(i) for i in sorted(assets)] if page == 1 else []
                body = json.dumps(listing).encode()
                etag = '"' + hashlib.sha1(body).hexdigest() + '"'
                if self.headers.get("If-None-Match") == etag:
                    self.send_response(304)
                    self.send_header("ETag", etag)
                    self.end_headers()
                    return
                self.send_response(200)
                self.send_header("Content-Type", "application/json")
                self.send_header("ETag", etag)
                self.send_header("Content-Length", str(len(body)))
                self.end_headers()
                self.wfile.write(body)
                return
            m = re.fullmatch(r"/repos/[^/]+/[^/]+/releases/assets/(\d+)", path)
            if m:
                asset_id = int(m.group(1))
                with lock:
                    if asset_id not in assets:
                        return self._send(404, {"message": "Not Found"})
                    meta = asset_json(asset_id)
                if self.headers.get("Accept") == "application/octet-stream":
                    host = self.headers.get("Host", "127.0.0.1")
                    self.send_response(302)
                    self.send_header("Location", f"http://{host}/download/{asset_id}")
                    self.send_header("Content-Length", "0")
                    self.end_headers()
                    return
                return self._send(200, meta)
            self._send(404, {"message": "Not Found"})

        def do_POST(self):
            if not self._authorized(write=True):
                return
            u = urlparse(self.path)
            if not re.fullmatch(rf"/repos/[^/]+/[^/]+/releases/{RELEASE_ID}/assets", u.path):
                return self._send(404, {"message": "Not Found"})
            name = parse_qs(u.query).get("name", [""])[0]
            body = self.rfile.read(int(self.headers.get("Content-Length", 0)))
            if not re.fullmatch(r"[0-9a-f]{16}\.(jpg|pending)", name):
                return self._send(422, {"message": f"unexpected asset name {name!r}"})
            with open(os.path.join(out_dir, name), "wb") as f:
                f.write(body)
            with lock:
                asset_id = next(ids)
                assets[asset_id] = {
                    "name": name, "size": len(body),
                    "digest": "sha256:" + hashlib.sha256(body).hexdigest(),
                    "created_at": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()),
                }
                meta = asset_json(asset_id)
            self._send(201, meta)

        def do_DELETE(self):
            if not self._authorized(write=True):
                return
            m = re.fullmatch(r"/repos/[^/]+/[^/]+/releases/assets/(\d+)", urlparse(self.path).path)
            with lock:
                if not m or int(m.group(1)) not in assets:
                    return self._send(404, {"message": "Not Found"})
                name = assets.pop(int(m.group(1)))["name"]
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
    p.add_argument("--read-only-token", help="a token that can read but not upload or delete")
    a = p.parse_args()
    os.makedirs(a.out_dir, exist_ok=True)
    print(f"mock GitHub API on :{a.port}, writing to {a.out_dir}", flush=True)
    ThreadingHTTPServer(("127.0.0.1", a.port), make_handler(a.out_dir, a.token, a.read_only_token)).serve_forever()


if __name__ == "__main__":
    sys.exit(main())
