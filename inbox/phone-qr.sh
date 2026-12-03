#!/usr/bin/env bash
# Show the inbox settings for the Android app as a QR code in the terminal.
# In the app: gear → Scan QR code → Save.
#
#   inbox/phone-qr.sh [TOKEN_FILE]     (default ~/.config/photo-drop/phone-token)
#
# The QR holds the repo, the release tag and the phone token. The token goes from its file to
# qrencode through a pipe, so it is never on a command line or written to disk. Run `clear`
# after scanning. Needs qrencode (sudo apt install qrencode).
set -euo pipefail
dir="${PHOTO_DROP_CONFIG:-$HOME/.config/photo-drop}"
token_file="${1:-$dir/phone-token}"
command -v qrencode >/dev/null || { echo "Needs qrencode: sudo apt install qrencode" >&2; exit 1; }

python3 - "$dir/config.json" "$token_file" <<'EOF' | qrencode -t ansiutf8 -m 2
import json, os, sys
cfg = json.load(open(sys.argv[1]))
d = {"photo-drop": 1, "repo": cfg["repo"], "tag": cfg.get("tag", "inbox"),
     "token": open(sys.argv[2]).read().strip()}
if os.environ.get("PHOTO_DROP_API"):  # debug builds only: a mock API for testing
    d["api"] = os.environ["PHOTO_DROP_API"]
print(json.dumps(d, separators=(",", ":")), end="")
EOF
echo "Scan with Photo Drop: gear → Scan QR code. Then run: clear"
