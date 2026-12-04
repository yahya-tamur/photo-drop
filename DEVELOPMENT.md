# photo-drop: how it works

Technical notes for working on photo-drop. To set it up and use it, see the
[README](README.md).

```
phone app ── strip + downscale ──▶ private repo <you>/photo-drop-inbox
                                     release "inbox" → photos as release assets
                                     Action every 6 h deletes assets older than 6 h
                                              ▲
Claude Code / Cowork ── photo-drop plugin ────┘ fetches, then deletes
```

- **Photos never enter git history.** They're release assets, and deleting an asset removes
  it.
- **Retention:** the plugin deletes photos as soon as it returns them to Claude. The cleanup
  workflow removes the rest: it runs every 6 hours and deletes everything older than 6 h, so
  6–12 hours, though GitHub's scheduler often runs it late or skips runs. That uses about 120 Actions minutes a month of the user's own
  GitHub account. Both values are set at the top of `inbox/cleanup.yml`.
- **Tokens:** the phone and the computers each use a fine-grained token with Contents: Read
  and write on the inbox repo only. With a read-only computer token the plugin still returns
  photos but can't delete them, and says so.
- **Claude phone app / claude.ai:** these don't use the inbox. The Android app shares the
  stripped photo to the Claude app directly.

## Contents

| Path | What |
|---|---|
| `plugins/photo-drop/` | Claude plugin: a local MCP server (`server.py`, Python standard library only) |
| `plugins/image-test/` | Diagnostic plugin: checks that tool images reach Claude |
| `inbox/setup.sh` | Creates the private inbox repo, its cleanup workflow and release |
| `inbox/phone-qr.py` | Shows the phone's settings (repo, tag, phone token) as a QR code for the app |
| `inbox/cleanup.yml` | The cleanup workflow (installed into the inbox repo by `setup.sh`) |
| `android/` | The Android app (Kotlin, Jetpack Compose, CameraX) |
| `mock-phone/phone.py` | Stand-in for the Android app (needs Pillow) |

## Configuration

Each computer needs `config.json` and a `token` in `~/.config/photo-drop/` (see the
[README](README.md)); `token.txt` and `config.json.txt` are accepted too. The plugin uses
`$XDG_CONFIG_HOME/photo-drop/` if that is set. The environment variables `PHOTO_DROP_CONFIG`
(path to the config file) and `PHOTO_DROP_TOKEN` (the token itself) override the files.
`PHOTO_DROP_API` points the plugin at a mock API (tests only).

## Plugin tools

- `get_photos(expect, wait_seconds)` returns every photo in the inbox as images, oldest first,
  then deletes them from the inbox. Past 10 photos it returns the 10 oldest and says how many
  newer ones remain, so Claude calls again until the inbox is empty. With `wait_seconds`, it waits for
  uploads in progress or until `expect` photos are there.
- `list_recent_photos(limit)` lists names, upload times and sizes without deleting anything.

## Android app

One screen:
- Camera preview with flash, shutter and flip buttons.
- A strip of photos taken or added with **+** (any file, Downloads included). You can also
  share images into the app from other apps.
- **Share** hands the stripped photos to the Claude app, or to the share sheet if the Claude
  app isn't installed.
- **Send** uploads them to the inbox for Claude Code and Cowork. Each upload is checked
  against the size and SHA-256 `digest` GitHub reports for the stored asset. Sent photos get
  a check mark and stay in the strip.
- While the app is on screen it lists the inbox every 5 seconds (with `If-None-Match`, so an
  unchanged inbox costs no rate limit). Photos that left the inbox (Claude fetched them, or
  the cleanup ran) leave the strip; inbox photos the app doesn't have (sent from elsewhere,
  or before a restart) are downloaded and shown with a check mark.
- When you come back from Share, the app asks whether to clear the shared photos that
  weren't sent.
- Tapping a thumbnail shows that photo in place of the camera, inside fixed margins, with
  the edges of the previous and next photos showing at the sides (tap one to go to it).
  Pinch or double-tap to zoom. Its x badges delete single photos. Back returns to the camera.
- Long-pressing a thumbnail marks photos for deletion: **+** turns into a delete button.
  Back, or unmarking the last photo, leaves this mode. Deleting a sent photo deletes it from
  the inbox too.
- The gear opens the settings (repository, token), filled in by scanning the QR code.

Every photo is stripped when it's added (see *Stripping* below). Copies are kept only in the
app's cache and cleared on the next launch.

Build it with Android Studio, or from the command line:

```bash
cd android
JAVA_HOME=/opt/android-studio/jbr ANDROID_HOME=~/Android/Sdk ./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Needs Android 10 or later.

**Release build:** signed with a key kept outside the repo, in
`~/.android/photo-drop-release.properties` (`storeFile`, `storePassword`, `keyAlias`,
`keyPassword`). Use `-PphotoDropSigning=FILE` to point at another file. Without the file,
`assembleRelease` builds an unsigned APK. Keep the key: Android only installs an update
signed with the same key.

```bash
cd android
JAVA_HOME=/opt/android-studio/jbr ANDROID_HOME=~/Android/Sdk ./gradlew assembleRelease
# → app/build/outputs/apk/release/app-release.apk
```

**QR code format** (`inbox/phone-qr.py` → Settings → Scan QR code): compact JSON
`{"photo-drop":1,"repo":"owner/name","tag":"inbox","token":"…"}`, plus `"api"` when
`PHOTO_DROP_API` is set (only debug builds use it). Scanning uses Google's code scanner from
Play services, so the app doesn't need its own camera permission for it.

**Emulator testing without GitHub:** debug builds have an extra "API URL" setting.

```bash
python3 android/tools/mock_github.py /tmp/mock-inbox
```

The same mock serves the plugin: run it with `PHOTO_DROP_API=http://127.0.0.1:8765` and
`PHOTO_DROP_TOKEN=test-token`. `--read-only-token T` adds a token that gets 403 on changes.

Then in the app's settings enter repo `test/inbox`, token `test-token`, and API URL
`http://10.0.2.2:8765`. Uploaded files appear in `/tmp/mock-inbox`.

## Mock phone

```bash
mock-phone/phone.py capture              # fake camera photo with fake GPS/camera EXIF → strip → upload
mock-phone/phone.py capture --delay 15   # imitate a slow upload
mock-phone/phone.py upload IMG.jpg ...   # strip and upload real images
mock-phone/phone.py strip IMG.jpg -o out.jpg
mock-phone/phone.py list                 # list the inbox
mock-phone/phone.py clear                # delete everything in the inbox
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
