#!/usr/bin/env python3
"""Sets up photo-drop on a computer. The /photo-drop:setup skill drives it; it works by hand too.

    python3 setup_tool.py status                 what is set up, as JSON
    python3 setup_tool.py create-inbox [NAME]    create <you>/NAME (default photo-drop-inbox), needs gh
    python3 setup_tool.py use-inbox OWNER/NAME   use an inbox that already exists
    python3 setup_tool.py check-token [--write]  test this computer's token (--write: can it delete?)
    python3 setup_tool.py phone-token-file       create an empty phone-token file to paste into
    python3 setup_tool.py check-phone-token      test the phone token saved in phone-token
    python3 setup_tool.py qr                     show the phone's settings as a QR code
    python3 setup_tool.py delete-phone-token     delete phone-token from this computer

Tokens are read from their files and sent only to GitHub. Nothing here prints a token, except
`qr`, which puts the phone token in the QR code: run it yourself, in a terminal, never through
Claude. Python standard library only; `create-inbox` also needs the GitHub CLI (gh).
"""

import json
import os
import secrets
import shutil
import subprocess
import sys
import tempfile
import urllib.error
import urllib.parse
import urllib.request

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import server  # noqa: E402  (the plugin's MCP server: same folder, same config rules)

TAG = "inbox"
DEFAULT_NAME = "photo-drop-inbox"
LEGACY_WORKFLOW = ".github/workflows/cleanup.yml"


def fail(msg):
    print(f"✘ {msg}", file=sys.stderr)
    sys.exit(1)


# ---------------------------------------------------------------- files


def folder():
    return server.config_dir()


def path_of(name):
    """The file in the photo-drop folder, or its Notepad-style .txt twin if only that exists."""
    p = os.path.join(folder(), name)
    return p + ".txt" if not os.path.exists(p) and os.path.exists(p + ".txt") else p


def read_config():
    """The config, or None if missing, unreadable or still the placeholder."""
    try:
        with open(path_of("config.json"), encoding="utf-8-sig") as f:
            cfg = json.load(f)
    except (OSError, ValueError):
        return None
    repo = cfg.get("repo")
    if not isinstance(repo, str) or "/" not in repo or repo == server.PLACEHOLDER_REPO:
        return None
    cfg.setdefault("tag", TAG)
    return cfg


def write_config(repo, tag=TAG, replace=False):
    current = read_config()
    if current and current["repo"] != repo and not replace:
        fail(f"{path_of('config.json')} already points at {current['repo']}. "
             "Run again with --replace to switch to " + repo + ".")
    os.makedirs(folder(), mode=0o700, exist_ok=True)
    target = os.path.join(folder(), "config.json")
    with open(target, "w", encoding="utf-8") as f:
        f.write(json.dumps({"repo": repo, "tag": tag}, indent=2) + "\n")
    # A Notepad twin would now be ignored, but would confuse a person reading the folder.
    if os.path.exists(target + ".txt"):
        os.remove(target + ".txt")
    print(f"✔ wrote {target} ({repo})")


def token_state(name):
    """'missing', 'empty' or 'filled', without reading the token into the output."""
    p = path_of(name)
    if not os.path.exists(p):
        return "missing"
    with open(p, encoding="utf-8-sig") as f:
        return "filled" if f.read().strip() else "empty"


def read_token(name):
    with open(path_of(name), encoding="utf-8-sig") as f:
        return f.read().strip()


# ---------------------------------------------------------------- GitHub with a device token


def uploads_base():
    if os.environ.get("PHOTO_DROP_API"):  # tests: the mock serves uploads too
        return server.API
    return "https://uploads.github.com"


def request(token, url, method="GET", body=None, content_type=None):
    req = urllib.request.Request(url, data=body, method=method, headers={
        "Accept": "application/vnd.github+json", "User-Agent": server.USER_AGENT,
        "Authorization": f"Bearer {token}",
    })
    if content_type:
        req.add_header("Content-Type", content_type)
    try:
        with urllib.request.urlopen(req, timeout=30) as resp:
            data = resp.read()
            return resp.status, (json.loads(data) if data else None)
    except urllib.error.HTTPError as e:
        return e.code, None
    except urllib.error.URLError as e:
        fail(f"Could not reach GitHub: {e.reason}")


def check(token, repo, tag, write):
    """Tests a token against the inbox. Returns (ok, list of result lines)."""
    lines = []
    code, info = request(token, f"{server.API}/repos/{repo}")
    if code == 401:
        return False, ["✘ GitHub rejected the token: it's wrong, expired or revoked."]
    if code in (403, 404):
        return False, [f"✘ The token can't see {repo}. Give it access to that repository "
                       "(Repository access → Only select repositories)."]
    if code != 200:
        return False, [f"✘ GitHub answered {code} for {repo}."]
    if info and info.get("private") is False:
        return False, [f"✘ {repo} is public. The inbox must be a private repository."]
    lines.append(f"✔ the token can read {repo}")

    code, rel = request(token, f"{server.API}/repos/{repo}/releases/tags/{urllib.parse.quote(tag)}")
    if code != 200:
        return False, lines + [f"✘ {repo} has no published release tagged '{tag}'. "
                               "create-inbox adds it (needs gh)."]
    lines.append(f"✔ release '{tag}' found")
    if not write:
        return True, lines

    # Upload a tiny marker named like the phone's, then delete it: the same calls Send and the
    # plugin make. Markers are ignored by the plugin, and this one lives for under a second.
    name = secrets.token_hex(8) + ".pending"
    code, asset = request(
        token, f"{uploads_base()}/repos/{repo}/releases/{rel['id']}/assets?name={name}",
        method="POST", body=b"1", content_type="application/octet-stream")
    if code in (401, 403):
        return False, lines + ["✘ The token can only read. Give it Permissions → Contents: "
                               "Read and write."]
    if code != 201:
        return False, lines + [f"✘ Test upload failed ({code})."]
    code, _ = request(token, f"{server.API}/repos/{repo}/releases/assets/{asset['id']}", method="DELETE")
    if code != 204:
        return False, lines + [f"✘ Uploaded a test file but couldn't delete it ({code}): {name} "
                               "is left in the inbox."]
    lines.append("✔ the token can upload and delete")
    return True, lines


# ---------------------------------------------------------------- gh


def gh(*args, check_rc=True):
    try:
        r = subprocess.run(["gh", *args], capture_output=True, text=True)
    except FileNotFoundError:
        fail("This needs the GitHub CLI: install it from https://cli.github.com/ and run "
             "`gh auth login`.")
    if check_rc and r.returncode != 0:
        fail(f"gh {' '.join(args[:2])} failed: {r.stderr.strip()}")
    return r


def gh_login():
    if not shutil.which("gh"):
        return None
    r = gh("api", "user", "--jq", ".login", check_rc=False)
    return r.stdout.strip() if r.returncode == 0 else None


def remove_legacy_workflow(repo):
    """Older versions installed a scheduled cleanup workflow; photos now stay until fetched."""
    if gh("api", f"repos/{repo}/contents/{LEGACY_WORKFLOW}", check_rc=False).returncode != 0:
        return
    with tempfile.TemporaryDirectory() as tmp:
        clone = os.path.join(tmp, "inbox")
        gh("repo", "clone", repo, clone, "--", "-q")
        for cmd in (["rm", "-q", LEGACY_WORKFLOW], ["commit", "-qm", "Remove photo cleanup workflow"], ["push", "-q"]):
            r = subprocess.run(["git", "-C", clone, *cmd], capture_output=True, text=True)
            if r.returncode != 0:
                print(f"! couldn't remove the old cleanup workflow ({r.stderr.strip()}). "
                      f"Delete {LEGACY_WORKFLOW} in {repo} on GitHub.")
                return
    print("✔ removed the old cleanup workflow")


# ---------------------------------------------------------------- commands


def cmd_status(_args):
    cfg = read_config()
    state = {
        "folder": folder(),
        "config": path_of("config.json"),
        "repo": cfg["repo"] if cfg else None,
        "token_file": path_of("token"),
        "token": token_state("token"),
        "phone_token_file": path_of("phone-token"),
        "phone_token": token_state("phone-token"),
        "gh_login": gh_login(),
        "python": sys.executable,
    }
    if state["gh_login"] and not cfg:
        r = gh("repo", "view", f"{state['gh_login']}/{DEFAULT_NAME}", "--json", "visibility",
               "--jq", ".visibility", check_rc=False)
        state["default_inbox"] = (
            {"repo": f"{state['gh_login']}/{DEFAULT_NAME}", "visibility": r.stdout.strip()}
            if r.returncode == 0 else None)
    print(json.dumps(state, indent=2))


def cmd_create_inbox(args):
    name = args[0] if args and not args[0].startswith("-") else DEFAULT_NAME
    login = gh_login() or fail("gh isn't logged in: run `gh auth login` first.")
    repo = name if "/" in name else f"{login}/{name}"
    r = gh("repo", "view", repo, "--json", "visibility", "--jq", ".visibility", check_rc=False)
    if r.returncode == 0:
        if r.stdout.strip() != "PRIVATE":
            fail(f"{repo} exists and is not private. Refusing to use it.")
        print(f"✔ {repo} exists and is private")
    else:
        gh("repo", "create", repo, "--private", "--add-readme", "--description",
           "Private photo inbox for photo-drop. Photos are release assets, deleted once Claude fetches them.")
        print(f"✔ created private repo {repo}")
    remove_legacy_workflow(repo)
    if gh("release", "view", TAG, "--repo", repo, check_rc=False).returncode == 0:
        print(f"✔ release '{TAG}' exists")
    else:
        # Published, not draft, so the devices' fine-grained tokens can see it.
        gh("release", "create", TAG, "--repo", repo, "--title", "Photo inbox",
           "--notes", "Photos uploaded from the phone. Claude deletes each one once it fetches it.")
        print(f"✔ created release '{TAG}'")
    write_config(repo, replace="--replace" in args)


def cmd_use_inbox(args):
    repos = [a for a in args if not a.startswith("-")]
    if len(repos) != 1 or repos[0].count("/") != 1:
        fail("Usage: use-inbox OWNER/NAME [--replace]")
    repo = repos[0]
    if gh_login():
        r = gh("repo", "view", repo, "--json", "visibility", "--jq", ".visibility", check_rc=False)
        if r.returncode == 0 and r.stdout.strip() != "PRIVATE":
            fail(f"{repo} is not private. Refusing to use it.")
        if r.returncode == 0:
            print(f"✔ {repo} exists and is private")
    write_config(repo, replace="--replace" in args)


def _check_file(name, write):
    cfg = read_config() or fail("Set up the inbox first (create-inbox or use-inbox).")
    state = token_state(name)
    if state != "filled":
        fail(f"{path_of(name)} is {state}. Paste the token into it and save.")
    ok, lines = check(read_token(name), cfg["repo"], cfg.get("tag", TAG), write)
    print("\n".join(lines))
    sys.exit(0 if ok else 1)


def cmd_check_token(args):
    _check_file("token", write="--write" in args)


def cmd_phone_token_file(_args):
    p = path_of("phone-token")
    if not os.path.exists(p):
        os.close(os.open(p, os.O_CREAT | os.O_EXCL | os.O_WRONLY, 0o600))
    print(p)


def cmd_check_phone_token(_args):
    _check_file("phone-token", write=True)


def cmd_qr(_args):
    cfg = read_config() or fail("Set up the inbox first (create-inbox or use-inbox).")
    if token_state("phone-token") != "filled":
        fail(f"Paste the phone token into {path_of('phone-token')} first.")
    data = {"photo-drop": 1, "repo": cfg["repo"], "tag": cfg.get("tag", TAG), "token": read_token("phone-token")}
    if os.environ.get("PHOTO_DROP_API_FOR_PHONE"):  # debug builds only: a mock API for testing
        data["api"] = os.environ["PHOTO_DROP_API_FOR_PHONE"]
    payload = json.dumps(data, separators=(",", ":"))
    try:
        import segno
    except ImportError:
        segno = None
    if segno:
        segno.make(payload, error="m").terminal(compact=True, border=2)
    elif shutil.which("qrencode"):
        subprocess.run(["qrencode", "-t", "ansiutf8", "-m", "2"], input=payload.encode(), check=True)
    else:
        fail("Needs a QR library: pip install segno (or install qrencode).")
    print("In Photo Drop: gear → Scan QR code → Save. Then clear this terminal.")


def cmd_delete_phone_token(_args):
    removed = [p for p in (os.path.join(folder(), "phone-token"), os.path.join(folder(), "phone-token.txt"))
               if os.path.exists(p)]
    for p in removed:
        os.remove(p)
    print("✔ deleted " + ", ".join(removed) if removed else "✔ no phone-token on this computer")


COMMANDS = {
    "status": cmd_status, "create-inbox": cmd_create_inbox, "use-inbox": cmd_use_inbox,
    "check-token": cmd_check_token, "phone-token-file": cmd_phone_token_file, "check-phone-token": cmd_check_phone_token, "qr": cmd_qr,
    "delete-phone-token": cmd_delete_phone_token,
}


def main():
    if len(sys.argv) < 2 or sys.argv[1] not in COMMANDS:
        print(__doc__.strip())
        sys.exit(2)
    server.create_placeholders()
    COMMANDS[sys.argv[1]](sys.argv[2:])


if __name__ == "__main__":
    main()
