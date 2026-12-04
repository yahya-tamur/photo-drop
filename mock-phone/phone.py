#!/usr/bin/env python3
"""Mock of the photo-drop Android app, for testing the inbox and the Claude plugin.

It runs the same steps the real app will:
  decode → apply rotation to the pixels → downscale (1600 px long edge)
  → copy pixels into a fresh image (no metadata survives) → JPEG q85 → random name
  → upload <id>.pending marker → upload <id>.jpg → delete marker

Usage:
  phone.py capture [--delay S]        make a fake camera photo (with fake GPS/camera EXIF) and upload it
  phone.py upload IMAGE... [--delay S] strip and upload existing images
  phone.py strip IMAGE -o OUT.jpg      only strip/downscale locally, no upload
  phone.py list                        list assets in the inbox
  phone.py clear                       delete every asset in the inbox

--delay S waits S seconds between the marker and the real upload, to imitate
a slow mobile upload (Claude should see "upload in progress" meanwhile).

Token: PHOTO_DROP_PHONE_TOKEN, else phone-token in the photo-drop folder
(a fine-grained token with Contents: read & write on the inbox repo only).
--gh-token uses your `gh` login instead (broader access; for quick testing).
Requires Pillow.
"""

import argparse
import io
import json
import os
import secrets
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

from PIL import Image, ImageDraw, ImageFont, ImageOps

API = "https://api.github.com"
UPLOADS = "https://uploads.github.com"
MAX_EDGE = 1600
QUALITY = 85


# ---------------------------------------------------------------- image processing


def strip(src):
    """Return JPEG bytes with no metadata, upright, downscaled. `src` is a path or bytes."""
    img = Image.open(io.BytesIO(src) if isinstance(src, bytes) else src)
    img = ImageOps.exif_transpose(img)  # bake orientation into pixels before EXIF is dropped
    img = img.convert("RGB")
    img.thumbnail((MAX_EDGE, MAX_EDGE), Image.Resampling.LANCZOS)
    clean = Image.new("RGB", img.size)  # fresh image: no EXIF, XMP, ICC or thumbnail carried over
    clean.paste(img)
    out = io.BytesIO()
    clean.save(out, "JPEG", quality=QUALITY, optimize=True)
    return out.getvalue()


def fake_camera_photo():
    """A 4000x3000 'camera' JPEG with identifying EXIF and a 90° orientation flag."""
    w, h = 3000, 4000  # portrait scene
    img = Image.new("RGB", (w, h))
    px = ImageDraw.Draw(img)
    for y in range(0, h, 20):  # vertical sky-to-ground gradient
        t = y / h
        px.rectangle([0, y, w, y + 20], fill=(int(90 + 120 * t), int(150 + 60 * t), int(230 - 150 * t)))
    px.ellipse([w * 0.6, h * 0.08, w * 0.85, h * 0.27], fill=(255, 220, 60))  # sun, top right
    try:
        font = ImageFont.truetype("DejaVuSans-Bold.ttf", 260)
    except OSError:
        font = ImageFont.load_default(size=260)
    stamp = time.strftime("%H:%M:%S")
    px.text((200, h * 0.45), "MOCK PHOTO", fill="black", font=font)
    px.text((200, h * 0.55), stamp, fill="black", font=font)
    px.text((200, h * 0.65), "this way up", fill=(120, 0, 0), font=font)

    # Phones often store the sensor image sideways plus "rotate 90° CW to display".
    stored = img.rotate(90, expand=True)
    exif = Image.Exif()
    exif[0x010F] = "MockPhone Inc"  # Make
    exif[0x0110] = "Mock 9 Pro"  # Model
    exif[0x0131] = "MockOS 15"  # Software
    exif[0x0132] = time.strftime("%Y:%m:%d %H:%M:%S")  # DateTime
    exif[0x0112] = 6  # Orientation: rotate 90° CW
    exif.get_ifd(0x8825).update(
        {1: "N", 2: (40.0, 26.0, 46.0), 3: "W", 4: (79.0, 58.0, 56.0)}  # GPS
    )
    out = io.BytesIO()
    stored.save(out, "JPEG", quality=92, exif=exif.tobytes())
    return out.getvalue(), stamp


# ---------------------------------------------------------------- GitHub


def config_dir():  # the same folder the plugin uses
    if os.name == "nt":
        return os.path.join(os.environ.get("APPDATA") or os.path.expanduser("~\\AppData\\Roaming"), "photo-drop")
    return os.path.join(os.environ.get("XDG_CONFIG_HOME") or os.path.expanduser("~/.config"), "photo-drop")


class Inbox:
    def __init__(self, use_gh_token=False):
        with open(os.path.join(config_dir(), "config.json")) as f:
            cfg = json.load(f)
        self.repo, self.tag = cfg["repo"], cfg.get("tag", "inbox")
        if use_gh_token:
            self.token = subprocess.check_output(["gh", "auth", "token"], text=True).strip()
        else:
            self.token = os.environ.get("PHOTO_DROP_PHONE_TOKEN")
            if not self.token:
                path = os.path.join(config_dir(), "phone-token")
                try:
                    self.token = open(path).read().strip()
                except FileNotFoundError:
                    sys.exit(f"No phone token: set PHOTO_DROP_PHONE_TOKEN, create {path}, or pass --gh-token.")
        self.release_id = self.call("GET", f"{API}/repos/{self.repo}/releases/tags/{self.tag}")["id"]

    def call(self, method, url, data=None, content_type=None):
        headers = {
            "Authorization": f"Bearer {self.token}",
            "Accept": "application/vnd.github+json",
            "User-Agent": "photo-drop-mock-phone",
        }
        if content_type:
            headers["Content-Type"] = content_type
        req = urllib.request.Request(url, data=data, method=method, headers=headers)
        try:
            with urllib.request.urlopen(req, timeout=120) as r:
                body = r.read()
                return json.loads(body) if body else None
        except urllib.error.HTTPError as e:
            sys.exit(f"GitHub {e.code} on {method} {url}: {e.read().decode(errors='replace')[:300]}")

    def upload(self, name, data, content_type):
        q = urllib.parse.urlencode({"name": name})
        return self.call(
            "POST", f"{UPLOADS}/repos/{self.repo}/releases/{self.release_id}/assets?{q}", data, content_type
        )

    def delete(self, asset_id):
        self.call("DELETE", f"{API}/repos/{self.repo}/releases/assets/{asset_id}")

    def assets(self):
        out, page = [], 1
        while True:
            batch = self.call("GET", f"{API}/repos/{self.repo}/releases/{self.release_id}/assets?per_page=100&page={page}")
            out += batch
            if len(batch) < 100:
                return out
            page += 1

    def send_photo(self, jpeg, delay=0.0):
        """The app's upload sequence: marker, photo, remove marker."""
        name = secrets.token_hex(8)
        marker = self.upload(f"{name}.pending", b"1", "application/octet-stream")
        print(f"  marker {name}.pending uploaded")
        if delay:
            print(f"  simulating a slow upload: {delay:g} s")
            time.sleep(delay)
        asset = self.upload(f"{name}.jpg", jpeg, "image/jpeg")
        self.delete(marker["id"])
        print(f"  ✔ {asset['name']}  {asset['size'] // 1024} KB")
        return asset


# ---------------------------------------------------------------- CLI


def main():
    p = argparse.ArgumentParser(description="Mock photo-drop phone app")
    p.add_argument("--gh-token", action="store_true", help="use your gh login instead of the phone token")
    sub = p.add_subparsers(dest="cmd", required=True)
    c = sub.add_parser("capture")
    c.add_argument("--delay", type=float, default=0)
    c.add_argument("--keep-original", metavar="PATH", help="also save the unstripped fake photo here")
    u = sub.add_parser("upload")
    u.add_argument("images", nargs="+")
    u.add_argument("--delay", type=float, default=0)
    s = sub.add_parser("strip")
    s.add_argument("image")
    s.add_argument("-o", "--output", required=True)
    sub.add_parser("list")
    sub.add_parser("clear")
    a = p.parse_args()

    if a.cmd == "strip":
        open(a.output, "wb").write(strip(a.image))
        print(f"wrote {a.output}")
        return

    inbox = Inbox(a.gh_token)
    if a.cmd == "capture":
        original, stamp = fake_camera_photo()
        if a.keep_original:
            open(a.keep_original, "wb").write(original)
        print(f"captured mock photo (stamp {stamp}, {len(original) // 1024} KB with EXIF)")
        inbox.send_photo(strip(original), a.delay)
    elif a.cmd == "upload":
        for path in a.images:
            print(path)
            inbox.send_photo(strip(path), a.delay)
    elif a.cmd == "list":
        for x in sorted(inbox.assets(), key=lambda x: x["created_at"]):
            print(f"{x['created_at']}  {x['size'] // 1024:>5} KB  {x['state']:<8} {x['name']}")
    elif a.cmd == "clear":
        for x in inbox.assets():
            inbox.delete(x["id"])
            print(f"deleted {x['name']}")


if __name__ == "__main__":
    main()
