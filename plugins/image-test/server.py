#!/usr/bin/env python3
"""Minimal stdio MCP server, standard library only.

One tool, `get_test_image`, returns a PNG with four colored quadrants in a
random order and a random 3-digit number in the middle. The tool's text output
does NOT reveal either, so if Claude can name them, it really saw the image.
The correct answer is appended to ~/.cache/photo-drop-test/answers.log.
"""

import base64
import json
import os
import random
import struct
import sys
import time
import zlib

SERVER_NAME = "image-test"
SERVER_VERSION = "0.1.0"
DEFAULT_PROTOCOL = "2025-06-18"

COLORS = {
    "red": (220, 40, 40),
    "green": (40, 170, 60),
    "blue": (40, 80, 220),
    "yellow": (240, 210, 30),
}

# 5x7 bitmap digits.
FONT = {
    "0": ["01110", "10001", "10011", "10101", "11001", "10001", "01110"],
    "1": ["00100", "01100", "00100", "00100", "00100", "00100", "01110"],
    "2": ["01110", "10001", "00001", "00010", "00100", "01000", "11111"],
    "3": ["11110", "00001", "00001", "01110", "00001", "00001", "11110"],
    "4": ["00010", "00110", "01010", "10010", "11111", "00010", "00010"],
    "5": ["11111", "10000", "11110", "00001", "00001", "10001", "01110"],
    "6": ["00110", "01000", "10000", "11110", "10001", "10001", "01110"],
    "7": ["11111", "00001", "00010", "00100", "01000", "01000", "01000"],
    "8": ["01110", "10001", "10001", "01110", "10001", "10001", "01110"],
    "9": ["01110", "10001", "10001", "01111", "00001", "00010", "01100"],
}

SIZE = 512
SCALE = 14  # pixel size of one font dot


def make_image():
    order = random.sample(list(COLORS), 4)  # TL, TR, BL, BR
    number = f"{random.randint(100, 999)}"

    img = [[(0, 0, 0)] * SIZE for _ in range(SIZE)]
    half = SIZE // 2
    for y in range(SIZE):
        row = img[y]
        for x in range(SIZE):
            row[x] = COLORS[order[(y >= half) * 2 + (x >= half)]]

    # White box with the number in black.
    glyph_w, glyph_h, gap = 5 * SCALE, 7 * SCALE, 2 * SCALE
    text_w = 3 * glyph_w + 2 * gap
    pad = SCALE * 2
    x0, y0 = (SIZE - text_w) // 2, (SIZE - glyph_h) // 2
    for y in range(y0 - pad, y0 + glyph_h + pad):
        for x in range(x0 - pad, x0 + text_w + pad):
            img[y][x] = (255, 255, 255)
    for i, ch in enumerate(number):
        gx = x0 + i * (glyph_w + gap)
        for r, bits in enumerate(FONT[ch]):
            for c, bit in enumerate(bits):
                if bit == "1":
                    for y in range(y0 + r * SCALE, y0 + (r + 1) * SCALE):
                        for x in range(gx + c * SCALE, gx + (c + 1) * SCALE):
                            img[y][x] = (0, 0, 0)

    return encode_png(img), order, number


def encode_png(img):
    raw = b"".join(b"\x00" + bytes(v for px in row for v in px) for row in img)

    def chunk(kind, data):
        body = kind + data
        return struct.pack(">I", len(data)) + body + struct.pack(">I", zlib.crc32(body))

    h, w = len(img), len(img[0])
    return (
        b"\x89PNG\r\n\x1a\n"
        + chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 2, 0, 0, 0))
        + chunk(b"IDAT", zlib.compress(raw, 9))
        + chunk(b"IEND", b"")
    )


def log_answer(order, number):
    path = os.path.join(
        os.environ.get("XDG_CACHE_HOME", os.path.expanduser("~/.cache")),
        "photo-drop-test",
        "answers.log",
    )
    try:
        os.makedirs(os.path.dirname(path), exist_ok=True)
        with open(path, "a") as f:
            f.write(
                f"{time.strftime('%Y-%m-%d %H:%M:%S')}  number={number}  "
                f"TL={order[0]} TR={order[1]} BL={order[2]} BR={order[3]}\n"
            )
    except OSError as e:
        print(f"could not write answer log: {e}", file=sys.stderr)


TOOL = {
    "name": "get_test_image",
    "description": (
        "Returns a freshly generated test image. After calling it, tell the user "
        "the number in the middle and the color of each quadrant."
    ),
    "inputSchema": {"type": "object", "properties": {}, "additionalProperties": False},
}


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
        return {"tools": [TOOL]}
    if method == "tools/call":
        if params.get("name") != TOOL["name"]:
            raise ValueError(f"unknown tool {params.get('name')!r}")
        png, order, number = make_image()
        log_answer(order, number)
        return {
            "content": [
                {
                    "type": "text",
                    "text": "Test image attached. Report the number and the four quadrant colors.",
                },
                {
                    "type": "image",
                    "data": base64.b64encode(png).decode(),
                    "mimeType": "image/png",
                },
            ]
        }
    raise LookupError(method)


def main():
    for line in sys.stdin:
        line = line.strip()
        if not line:
            continue
        try:
            msg = json.loads(line)
        except json.JSONDecodeError:
            continue
        if "id" not in msg:  # notification, e.g. notifications/initialized
            continue
        reply = {"jsonrpc": "2.0", "id": msg["id"]}
        try:
            reply["result"] = handle(msg)
        except LookupError as e:
            reply["error"] = {"code": -32601, "message": f"method not found: {e}"}
        except Exception as e:  # noqa: BLE001
            reply["error"] = {"code": -32603, "message": str(e)}
        sys.stdout.write(json.dumps(reply) + "\n")
        sys.stdout.flush()


if __name__ == "__main__":
    main()
