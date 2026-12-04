#!/usr/bin/env python3
"""photo-drop MCP server (stdio, Python standard library only).

Reads photos that the phone uploaded as assets of one GitHub release in a
private "inbox" repository, and returns them to Claude as image content.

Configuration (see the repo README):
  ~/.config/photo-drop/config.json   {"repo": "owner/photo-drop-inbox", "tag": "inbox"}
  ~/.config/photo-drop/token         a fine-grained token with Contents: read on that repo
  (On Windows that folder is C:\\Users\\<you>\\.config\\photo-drop. Notepad's
  token.txt and config.json.txt are accepted too.)
  PHOTO_DROP_TOKEN / PHOTO_DROP_CONFIG environment variables override the files.

Upload protocol used by the phone:
  1. upload  <id>.pending   (tiny marker: "an upload is in progress")
  2. upload  <id>.jpg
  3. delete  <id>.pending
"""

import base64
import json
import os
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from datetime import datetime, timezone

SERVER_NAME = "photo-drop"
SERVER_VERSION = "0.1.0"
DEFAULT_PROTOCOL = "2025-06-18"
API = "https://api.github.com"
USER_AGENT = "photo-drop-mcp/" + SERVER_VERSION

IMAGE_TYPES = {".jpg": "image/jpeg", ".jpeg": "image/jpeg", ".png": "image/png", ".webp": "image/webp"}
PENDING_SUFFIX = ".pending"
STALE_PENDING_SECONDS = 10 * 60  # markers older than this are leftovers from failed uploads
MAX_COUNT = 10
MAX_WAIT = 300
POLL_INTERVAL = 2.0


# ---------------------------------------------------------------- config


class ConfigError(Exception):
    pass


def config_dir():
    base = os.environ.get("XDG_CONFIG_HOME") or os.path.expanduser("~/.config")
    return os.path.join(base, "photo-drop")


def _existing(name):
    """The file in the config dir, or its Notepad-style "<name>.txt" twin if only that exists."""
    path = os.path.join(config_dir(), name)
    if not os.path.exists(path) and os.path.exists(path + ".txt"):
        return path + ".txt"
    return path


def load_config():
    path = os.environ.get("PHOTO_DROP_CONFIG") or _existing("config.json")
    try:
        # utf-8-sig: tolerate the byte-order mark some Windows editors write.
        with open(path, encoding="utf-8-sig") as f:
            cfg = json.load(f)
    except FileNotFoundError:
        raise ConfigError(
            f"photo-drop is not configured: {path} does not exist. "
            'Create it with {"repo": "<owner>/photo-drop-inbox", "tag": "inbox"} '
            "(see the photo-drop README)."
        )
    except json.JSONDecodeError as e:
        raise ConfigError(f"{path} is not valid JSON: {e}")
    if not isinstance(cfg.get("repo"), str) or "/" not in cfg["repo"]:
        raise ConfigError(f'{path} needs "repo": "<owner>/<name>".')
    cfg.setdefault("tag", "inbox")

    token = os.environ.get("PHOTO_DROP_TOKEN")
    if not token:
        token_path = os.path.expanduser(cfg.get("token_file") or _existing("token"))
        try:
            with open(token_path, encoding="utf-8-sig") as f:
                token = f.read().strip()
        except FileNotFoundError:
            raise ConfigError(
                f"No GitHub token: set PHOTO_DROP_TOKEN or put a read-only token in {token_path}."
            )
    if not token:
        raise ConfigError("The GitHub token is empty.")
    cfg["token"] = token
    return cfg


# ---------------------------------------------------------------- GitHub


class GitHub:
    def __init__(self, cfg):
        self.repo = cfg["repo"]
        self.tag = cfg["tag"]
        self.token = cfg["token"]
        self._release_id = None

    def _request(self, url, accept="application/vnd.github+json"):
        req = urllib.request.Request(url, headers={"Accept": accept, "User-Agent": USER_AGENT})
        # Not forwarded on redirects: asset downloads redirect to a pre-signed
        # storage URL that rejects an extra Authorization header.
        req.add_unredirected_header("Authorization", f"Bearer {self.token}")
        try:
            with urllib.request.urlopen(req, timeout=60) as resp:
                return resp.read()
        except urllib.error.HTTPError as e:
            detail = e.read().decode(errors="replace")[:300]
            if e.code in (401, 403):
                hint = " Check that the token is valid and has Contents: read on " + self.repo + "."
            elif e.code == 404:
                hint = (
                    f" Check that {self.repo} exists, the token can see it, and it has a "
                    f"published release tagged '{self.tag}'."
                )
            else:
                hint = ""
            raise RuntimeError(f"GitHub API error {e.code} for {url}: {detail}{hint}") from None
        except urllib.error.URLError as e:
            raise RuntimeError(f"Could not reach GitHub: {e.reason}") from None

    def _json(self, path):
        return json.loads(self._request(API + path))

    def release_id(self):
        if self._release_id is None:
            tag = urllib.parse.quote(self.tag, safe="")
            self._release_id = self._json(f"/repos/{self.repo}/releases/tags/{tag}")["id"]
        return self._release_id

    def assets(self):
        out, page = [], 1
        while True:
            batch = self._json(
                f"/repos/{self.repo}/releases/{self.release_id()}/assets?per_page=100&page={page}"
            )
            out.extend(batch)
            if len(batch) < 100:
                return out
            page += 1

    def download(self, asset):
        return self._request(
            f"{API}/repos/{self.repo}/releases/assets/{asset['id']}", accept="application/octet-stream"
        )


# ---------------------------------------------------------------- inbox logic


def parse_time(s):
    return datetime.strptime(s, "%Y-%m-%dT%H:%M:%SZ").replace(tzinfo=timezone.utc).timestamp()


def image_type(name):
    return IMAGE_TYPES.get(os.path.splitext(name)[1].lower())


def snapshot(gh):
    """Return (photos newest first, number of in-progress uploads)."""
    now = time.time()
    photos, pending = [], 0
    for a in gh.assets():
        a["_t"] = parse_time(a["created_at"])
        if a["name"].endswith(PENDING_SUFFIX):
            if now - a["_t"] < STALE_PENDING_SECONDS:
                pending += 1
        elif image_type(a["name"]) and a.get("state", "uploaded") == "uploaded":
            photos.append(a)
    photos.sort(key=lambda a: a["_t"], reverse=True)
    return photos, pending


def age(t):
    s = max(0, int(time.time() - t))
    if s < 90:
        return f"{s} s ago"
    if s < 90 * 60:
        return f"{round(s / 60)} min ago"
    return f"{s / 3600:.1f} h ago"


def describe(a):
    return f"{a['name']} (uploaded {age(a['_t'])}, {a['size'] // 1024} KB)"


def image_blocks(gh, photos):
    """Text label + image for each photo, oldest first so 'photo 1' is the earliest."""
    blocks = []
    ordered = sorted(photos, key=lambda a: a["_t"])
    for i, a in enumerate(ordered, 1):
        data = gh.download(a)
        blocks.append({"type": "text", "text": f"Photo {i} of {len(ordered)}: {describe(a)}"})
        blocks.append(
            {"type": "image", "data": base64.b64encode(data).decode(), "mimeType": image_type(a["name"])}
        )
    return blocks


# ---------------------------------------------------------------- tools


def tool_list_recent_photos(gh, args):
    limit = clamp_int(args.get("limit", 10), 1, 100)
    photos, pending = snapshot(gh)
    lines = [f"{len(photos)} photo(s) in the inbox, newest first:"]
    lines += [f"  {i}. {describe(a)}" for i, a in enumerate(photos[:limit], 1)]
    if len(photos) > limit:
        lines.append(f"  … and {len(photos) - limit} older")
    if pending:
        lines.append(f"{pending} upload(s) in progress.")
    return [{"type": "text", "text": "\n".join(lines)}]


def tool_get_recent_photos(gh, args):
    count = clamp_int(args.get("count", 1), 1, MAX_COUNT)
    wait = clamp_int(args.get("wait_seconds", 0), 0, MAX_WAIT)
    newer = args.get("newer_than_minutes")
    deadline = time.time() + wait

    while True:
        photos, pending = snapshot(gh)
        if newer is not None:
            cutoff = time.time() - float(newer) * 60
            photos = [a for a in photos if a["_t"] >= cutoff]
        ready = pending == 0 and len(photos) >= count
        if ready or time.time() >= deadline:
            break
        time.sleep(POLL_INTERVAL)

    chosen = photos[:count]
    notes = []
    if len(chosen) < count:
        notes.append(f"Asked for {count} photo(s) but only {len(chosen)} matched.")
    if pending:
        notes.append(f"{pending} upload(s) still in progress; call again with wait_seconds to wait for them.")
    if not chosen:
        return [{"type": "text", "text": " ".join(notes) or "The inbox is empty."}]
    blocks = image_blocks(gh, chosen)
    if notes:
        blocks.insert(0, {"type": "text", "text": " ".join(notes)})
    return blocks


def tool_get_photo(gh, args):
    name = args.get("name")
    photos, _ = snapshot(gh)
    for a in photos:
        if a["name"] == name:
            return image_blocks(gh, [a])
    raise ValueError(f"No photo named {name!r} in the inbox (photos are deleted 6-12 hours after upload).")


def clamp_int(v, lo, hi):
    try:
        v = int(v)
    except (TypeError, ValueError):
        raise ValueError(f"expected an integer, got {v!r}")
    return max(lo, min(hi, v))


TOOLS = [
    {
        "name": "get_recent_photos",
        "description": (
            "Get the most recent photo(s) the user took with their phone and uploaded to their "
            "photo-drop inbox, as images. Use when the user refers to a photo they just took or sent "
            "('look at the last photo', 'the two recent photos'). Photos are returned oldest first "
            "and labelled 'Photo 1 of N'. If the user says they are about to take or are still "
            "uploading a photo, set wait_seconds (e.g. 60) so the tool waits for uploads in progress."
        ),
        "inputSchema": {
            "type": "object",
            "properties": {
                "count": {"type": "integer", "minimum": 1, "maximum": MAX_COUNT, "default": 1,
                          "description": "How many of the newest photos to return."},
                "wait_seconds": {"type": "integer", "minimum": 0, "maximum": MAX_WAIT, "default": 0,
                                 "description": "Wait up to this long for uploads in progress, or until "
                                                "`count` matching photos exist."},
                "newer_than_minutes": {"type": "number", "minimum": 0,
                                       "description": "Only consider photos uploaded within this many minutes."},
            },
            "additionalProperties": False,
        },
    },
    {
        "name": "list_recent_photos",
        "description": "List photos in the user's photo-drop inbox (names, upload times, sizes) without "
                       "downloading them, and report uploads in progress.",
        "inputSchema": {
            "type": "object",
            "properties": {"limit": {"type": "integer", "minimum": 1, "maximum": 100, "default": 10}},
            "additionalProperties": False,
        },
    },
    {
        "name": "get_photo",
        "description": "Get one photo from the photo-drop inbox by its exact name (from list_recent_photos).",
        "inputSchema": {
            "type": "object",
            "properties": {"name": {"type": "string"}},
            "required": ["name"],
            "additionalProperties": False,
        },
    },
]
HANDLERS = {
    "get_recent_photos": tool_get_recent_photos,
    "list_recent_photos": tool_list_recent_photos,
    "get_photo": tool_get_photo,
}


# ---------------------------------------------------------------- MCP plumbing

_gh = None


def github():
    global _gh
    if _gh is None:
        _gh = GitHub(load_config())
    return _gh


def call_tool(params):
    name = params.get("name")
    if name not in HANDLERS:
        raise LookupError(f"unknown tool {name!r}")
    try:
        return {"content": HANDLERS[name](github(), params.get("arguments") or {})}
    except (ConfigError, RuntimeError, ValueError) as e:
        return {"content": [{"type": "text", "text": str(e)}], "isError": True}


def handle(msg):
    method = msg.get("method")
    params = msg.get("params") or {}
    if method == "initialize":
        return {
            "protocolVersion": params.get("protocolVersion", DEFAULT_PROTOCOL),
            "capabilities": {"tools": {}},
            "serverInfo": {"name": SERVER_NAME, "version": SERVER_VERSION},
        }
    if method == "ping":
        return {}
    if method == "tools/list":
        return {"tools": TOOLS}
    if method == "tools/call":
        return call_tool(params)
    raise LookupError(f"method not found: {method}")


def main():
    for line in sys.stdin:
        line = line.strip()
        if not line:
            continue
        try:
            msg = json.loads(line)
        except json.JSONDecodeError:
            continue
        if "id" not in msg:  # notifications need no reply
            continue
        reply = {"jsonrpc": "2.0", "id": msg["id"]}
        try:
            reply["result"] = handle(msg)
        except LookupError as e:
            reply["error"] = {"code": -32601, "message": str(e)}
        except Exception as e:  # noqa: BLE001
            reply["error"] = {"code": -32603, "message": f"{type(e).__name__}: {e}"}
        sys.stdout.write(json.dumps(reply) + "\n")
        sys.stdout.flush()


if __name__ == "__main__":
    main()
