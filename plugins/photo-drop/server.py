#!/usr/bin/env python3
"""photo-drop MCP server (stdio, Python standard library only).

Reads photos that the phone uploaded as assets of one GitHub release in a
private "inbox" repository, returns them to Claude as image content, and then
deletes them from the inbox.

Configuration (see the repo README), in the photo-drop folder:
  Linux, macOS: ~/.config/photo-drop (or $XDG_CONFIG_HOME/photo-drop)
  Windows:      %APPDATA%\\photo-drop
    config.json   {"repo": "owner/photo-drop-inbox", "tag": "inbox"}
    token         a fine-grained token with Contents: read and write on that repo
  The server creates the folder with placeholder files when it starts, so the user only
  fills them in. Notepad's token.txt and config.json.txt are accepted too.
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
SERVER_VERSION = "0.3.0"
DEFAULT_PROTOCOL = "2025-06-18"
API = os.environ.get("PHOTO_DROP_API", "https://api.github.com").rstrip("/")  # override: tests only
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


PLACEHOLDER_REPO = "your-username/photo-drop-inbox"


def config_dir():
    if os.name == "nt":
        return os.path.join(os.environ.get("APPDATA") or os.path.expanduser("~\\AppData\\Roaming"), "photo-drop")
    base = os.environ.get("XDG_CONFIG_HOME") or os.path.expanduser("~/.config")
    return os.path.join(base, "photo-drop")


def _has(folder, name):
    return any(os.path.exists(os.path.join(folder, n)) for n in (name, name + ".txt"))


def create_placeholders():
    """Creates the config folder with a placeholder config.json and an empty token file,
    so setting up means filling in two files. Never overwrites anything."""
    if os.environ.get("PHOTO_DROP_CONFIG"):
        return
    folder = config_dir()
    try:
        os.makedirs(folder, mode=0o700, exist_ok=True)
        if not _has(folder, "config.json"):
            with open(os.path.join(folder, "config.json"), "x", encoding="utf-8") as f:
                f.write(json.dumps({"repo": PLACEHOLDER_REPO, "tag": "inbox"}, indent=2) + "\n")
        if not _has(folder, "token"):
            os.close(os.open(os.path.join(folder, "token"), os.O_CREAT | os.O_EXCL | os.O_WRONLY, 0o600))
    except OSError:
        pass  # read-only home or similar: load_config explains what is missing


def not_set_up(folder, repo=True, token=True):
    steps = []
    if repo:
        steps.append('in config.json, replace "your-username" with your GitHub username')
    if token:
        steps.append("paste an access token into the file named token")
    return ConfigError(
        f"photo-drop isn't set up on this computer yet. Run /photo-drop:setup in Claude Code, "
        f"or in {folder}: {' and '.join(steps)} (see the photo-drop README). "
        "Don't paste the token into this conversation."
    )


def _existing(name):
    """The file in the config dir, or its Notepad-style "<name>.txt" twin if only that exists."""
    path = os.path.join(config_dir(), name)
    if not os.path.exists(path) and os.path.exists(path + ".txt"):
        return path + ".txt"
    return path


def load_config():
    create_placeholders()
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
    if cfg.get("repo") == PLACEHOLDER_REPO:
        token_file = _existing("token")
        has_token = bool(os.environ.get("PHOTO_DROP_TOKEN")) or (
            os.path.exists(token_file) and os.path.getsize(token_file) > 0)
        raise not_set_up(os.path.dirname(path), token=not has_token)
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
                f"No GitHub token: set PHOTO_DROP_TOKEN or put a token in {token_path}."
            )
    if not token:
        raise not_set_up(os.path.dirname(token_path), repo=False)
    cfg["token"] = token
    return cfg


# ---------------------------------------------------------------- GitHub


class GitHubError(RuntimeError):
    def __init__(self, code, message):
        super().__init__(message)
        self.code = code


class GitHub:
    def __init__(self, cfg):
        self.repo = cfg["repo"]
        self.tag = cfg["tag"]
        self.token = cfg["token"]
        self._release_id = None

    def _request(self, url, accept="application/vnd.github+json", method="GET"):
        req = urllib.request.Request(
            url, method=method, headers={"Accept": accept, "User-Agent": USER_AGENT}
        )
        # Not forwarded on redirects: asset downloads redirect to a pre-signed
        # storage URL that rejects an extra Authorization header.
        req.add_unredirected_header("Authorization", f"Bearer {self.token}")
        try:
            with urllib.request.urlopen(req, timeout=60) as resp:
                return resp.read()
        except urllib.error.HTTPError as e:
            detail = e.read().decode(errors="replace")[:300]
            if e.code in (401, 403):
                hint = (
                    " Check that the token is valid and has Contents: Read and write on "
                    + self.repo + "."
                )
            elif e.code == 404:
                hint = (
                    f" Check that {self.repo} exists, the token can see it, and it has a "
                    f"published release tagged '{self.tag}'."
                )
            else:
                hint = ""
            raise GitHubError(e.code, f"GitHub API error {e.code} for {url}: {detail}{hint}") from None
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

    def delete(self, asset):
        self._request(f"{API}/repos/{self.repo}/releases/assets/{asset['id']}", method="DELETE")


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
    """Text label + image for each photo, oldest first so 'photo 1' is the earliest.

    Once every photo has been downloaded, they are deleted from the inbox: from then on
    the copy in this conversation is the only one.
    """
    blocks = []
    ordered = sorted(photos, key=lambda a: a["_t"])
    for i, a in enumerate(ordered, 1):
        data = gh.download(a)
        blocks.append({"type": "text", "text": f"Photo {i} of {len(ordered)}: {describe(a)}"})
        blocks.append(
            {"type": "image", "data": base64.b64encode(data).decode(), "mimeType": image_type(a["name"])}
        )
    blocks.append({"type": "text", "text": delete_photos(gh, ordered)})
    return blocks


def delete_photos(gh, photos):
    """Delete the photos from the inbox; return a note for Claude saying what happened."""
    failed = None
    for a in photos:
        try:
            gh.delete(a)
        except GitHubError as e:
            if e.code == 404:  # already gone, e.g. fetched on another computer
                continue
            failed = e
            break
        except RuntimeError as e:
            failed = e
            break
    if failed is None:
        n = len(photos)
        return (f"{'This photo was' if n == 1 else f'These {n} photos were'} deleted from the inbox; "
                "the copy above is the only one now.")
    if isinstance(failed, GitHubError) and failed.code == 403:
        return ("Could not delete the photos from the inbox: this computer's token is read-only. "
                "They stay there until deleted in the Photo Drop app. To have Claude delete them, "
                "give the token Contents: Read and write (see the photo-drop README).")
    return (f"Could not delete the photos from the inbox ({failed}). "
            "They stay there until fetched again or deleted in the Photo Drop app.")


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


def tool_get_photos(gh, args):
    expect = clamp_int(args.get("expect", 1), 1, MAX_COUNT)
    wait = clamp_int(args.get("wait_seconds", 0), 0, MAX_WAIT)
    deadline = time.time() + wait

    while True:
        photos, pending = snapshot(gh)
        if (pending == 0 and len(photos) >= expect) or time.time() >= deadline:
            break
        time.sleep(POLL_INTERVAL)

    notes = []
    if pending:
        notes.append(f"{pending} upload(s) still in progress; call again with wait_seconds to wait for them.")
    if not photos:
        return [{"type": "text", "text": " ".join(notes) or "The inbox is empty."}]
    # Oldest first, so successive calls continue in the order the photos were sent.
    chosen = photos[-MAX_COUNT:]
    if len(photos) > MAX_COUNT:
        notes.append(f"{len(photos) - MAX_COUNT} newer photo(s) are still in the inbox; "
                     "call get_photos again now to get them.")
    blocks = image_blocks(gh, chosen)
    if notes:
        blocks.insert(0, {"type": "text", "text": " ".join(notes)})
    return blocks


def clamp_int(v, lo, hi):
    try:
        v = int(v)
    except (TypeError, ValueError):
        raise ValueError(f"expected an integer, got {v!r}")
    return max(lo, min(hi, v))


TOOLS = [
    {
        "name": "get_photos",
        "description": (
            "Get the photos the user sent from their phone to their photo-drop inbox, as images, "
            "and delete them from the inbox. Returns the photos in the inbox oldest first, labelled "
            f"'Photo 1 of N', at most {MAX_COUNT} per call (the oldest). Use when the user "
            "refers to photos they took or sent ('look at the photo I sent'). If the user says they "
            "are about to send or are still sending photos, set wait_seconds (e.g. 60) and expect "
            "(how many photos) so the tool waits for them. To see what is in the inbox without "
            "deleting anything, use list_recent_photos. If the result says more photos are still in the "
            "inbox, call again until you have them all."
        ),
        "inputSchema": {
            "type": "object",
            "properties": {
                "expect": {"type": "integer", "minimum": 1, "maximum": MAX_COUNT, "default": 1,
                           "description": "With wait_seconds: wait until at least this many photos are in "
                                          "the inbox."},
                "wait_seconds": {"type": "integer", "minimum": 0, "maximum": MAX_WAIT, "default": 0,
                                 "description": "Wait up to this long for uploads in progress, or until "
                                                "`expect` photos are in the inbox."},
            },
            "additionalProperties": False,
        },
    },
    {
        "name": "list_recent_photos",
        "description": "List photos in the user's photo-drop inbox (names, upload times, sizes) without "
                       "downloading or deleting them, and report uploads in progress.",
        "inputSchema": {
            "type": "object",
            "properties": {"limit": {"type": "integer", "minimum": 1, "maximum": 100, "default": 10}},
            "additionalProperties": False,
        },
    },
]
HANDLERS = {
    "get_photos": tool_get_photos,
    "list_recent_photos": tool_list_recent_photos,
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
    create_placeholders()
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
