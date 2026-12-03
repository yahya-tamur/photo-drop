# photo-drop

Take a photo on your phone, strip its metadata, and let Claude (Claude Code and Cowork) read
it for a day or two.

```
phone app ── strip + downscale ──▶ private repo <you>/photo-drop-inbox
                                     release "inbox" → photos as release assets
                                     daily Action deletes assets older than 24 h
                                              ▲
Claude Code / Cowork ── photo-drop plugin ────┘ (read-only token)
```

- **Photos never enter git history.** They're release assets, and deleting an asset removes
  it.
- **Retention:** photos stay 24–48 hours, because the daily cleanup deletes everything older
  than 24 h. That uses about 30 Actions minutes a month.
- **Tokens:** the phone and the computers each use a fine-grained token that can reach only
  the inbox repo.
- **Claude phone app / claude.ai:** these don't use the inbox. The Android app shares the
  stripped photo to the Claude app directly.

## Contents

| Path | What |
|---|---|
| `plugins/photo-drop/` | Claude plugin: a local MCP server (`server.py`, Python standard library only) |
| `plugins/image-test/` | Diagnostic plugin: checks that tool images reach Claude |
| `inbox/setup.sh` | Creates the private inbox repo, its cleanup workflow and release |
| `inbox/cleanup.yml` | The daily cleanup workflow (installed into the inbox repo by `setup.sh`) |
| `mock-phone/phone.py` | Stand-in for the Android app (needs Pillow) |

## Setup

1. **Create the inbox** (once, from any computer with `gh` logged in):

   ```bash
   inbox/setup.sh
   ```

   This creates the private repo `<you>/photo-drop-inbox`, installs the cleanup workflow,
   publishes the `inbox` release, and writes `~/.config/photo-drop/config.json`.

2. **Create two fine-grained tokens** at <https://github.com/settings/personal-access-tokens/new>.
   For both, set Repository access to "Only select repositories", then pick
   `photo-drop-inbox`.

   | Token | Permission (Repository → Contents) | Goes to |
   |---|---|---|
   | phone | Read and write | the Android app (mock: `~/.config/photo-drop/phone-token`) |
   | reader | Read-only | `~/.config/photo-drop/token` on each computer |

   Lock down the token files:

   ```bash
   chmod 600 ~/.config/photo-drop/token ~/.config/photo-drop/phone-token
   ```

3. **On each computer**, install the plugin. Claude Code and Cowork share plugin settings,
   so one install covers both.

   ```bash
   claude plugin marketplace add yahya-tamur/photo-drop
   claude plugin install photo-drop@photo-drop
   ```

   The plugin also needs `~/.config/photo-drop/config.json` (copy it from the first
   computer) and the reader token.

## Use

Ask Claude things like "look at the two recent photos", or "I'm about to take a photo,
wait for it". Tools:

- `get_recent_photos(count, wait_seconds, newer_than_minutes)` returns the newest photos as
  images, oldest first. With `wait_seconds`, it waits for uploads in progress.
- `list_recent_photos(limit)` lists names, upload times and sizes.
- `get_photo(name)` returns one photo by name.

## Mock phone

```bash
mock-phone/phone.py capture              # fake camera photo with fake GPS/camera EXIF → strip → upload
mock-phone/phone.py capture --delay 15   # imitate a slow upload
mock-phone/phone.py upload IMG.jpg ...   # strip and upload real images
mock-phone/phone.py strip IMG.jpg -o out.jpg
mock-phone/phone.py list | clear
```

Add `--gh-token` to use your `gh` login instead of the phone token (quick testing only).

**Upload protocol** (the Android app must do the same):
1. Upload `<random>.pending`.
2. Upload `<random>.jpg`.
3. Delete the marker.

The plugin treats markers younger than 10 minutes as "upload in progress".

**Stripping** (the Android app must do the same):
1. Decode the image.
2. Apply the EXIF rotation to the pixels.
3. Downscale to 1600 px on the long edge.
4. Copy the pixels into a fresh image.
5. Save as JPEG at quality 85.

Nothing from the original file (EXIF, GPS, XMP, ICC profile, thumbnail) survives.

## Testing images in Claude (diagnostic)

```bash
claude plugin install image-test@photo-drop
```

Ask Claude to "call get_test_image and tell me the number and the four quadrant colors",
then compare with the last line of `~/.cache/photo-drop-test/answers.log`.
