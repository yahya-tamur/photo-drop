#!/usr/bin/env python3
"""Show the inbox settings for the Android app as a QR code in the terminal.

    python3 inbox/phone-qr.py [TOKEN_FILE]     (Windows: py inbox\\phone-qr.py)

In the app: gear → Scan QR code → Save. The QR holds the repo, the release tag and the phone
token (default TOKEN_FILE: phone-token, or phone-token.txt, in the photo-drop config folder).
Clear the terminal after scanning.

Draws the code with the `segno` package if it is installed (pip install segno; works on
Windows), otherwise with the `qrencode` command. The token is never put on a command line.
"""
import json
import os
import shutil
import subprocess
import sys

cfg_dir = os.environ.get("PHOTO_DROP_CONFIG") or os.path.join(
    os.environ.get("XDG_CONFIG_HOME") or os.path.expanduser("~/.config"), "photo-drop")


def find(name):
    path = os.path.join(cfg_dir, name)
    return path + ".txt" if not os.path.exists(path) and os.path.exists(path + ".txt") else path


def main():
    with open(find("config.json"), encoding="utf-8-sig") as f:
        cfg = json.load(f)
    token_file = sys.argv[1] if len(sys.argv) > 1 else find("phone-token")
    with open(token_file, encoding="utf-8-sig") as f:
        token = f.read().strip()
    data = {"photo-drop": 1, "repo": cfg["repo"], "tag": cfg.get("tag", "inbox"), "token": token}
    if os.environ.get("PHOTO_DROP_API"):  # debug builds only: a mock API for testing
        data["api"] = os.environ["PHOTO_DROP_API"]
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
        sys.exit("Needs a QR library: pip install segno (or install qrencode).")
    print("Scan with Photo Drop: gear → Scan QR code. Then clear the terminal.")


if __name__ == "__main__":
    main()
