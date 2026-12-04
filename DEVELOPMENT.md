# photo-drop: how it works

Technical notes for working on photo-drop. To set it up and use it, see the
[README](README.md).

```
phone app ── strip + downscale ──▶ private repo <you>/photo-drop-inbox
                                     release "inbox" → photos as release assets
                                              ▲
Claude Code / Cowork ── photo-drop plugin ────┘ fetches, then deletes
```

- **Photos never enter git history.** They're release assets, and deleting an asset removes
  it.
- **Retention:** the plugin deletes photos as soon as it returns them to Claude. There is no
  scheduled cleanup (no GitHub Actions, so no Actions minutes): a photo Claude never fetches
  stays in the inbox, and in the app's strip, until it's deleted in the app. `create-inbox`
  removes the cleanup workflow that older versions installed.
- **Tokens:** the phone and the computers each use a fine-grained token with Contents: Read
  and write on the inbox repo only. With a read-only computer token the plugin still returns
  photos but can't delete them, and says so.
- **Claude phone app / claude.ai:** these don't use the inbox. The Android app shares the
  stripped photo to the Claude app directly.

## Contents

| Path | What |
|---|---|
| `plugins/photo-drop/` | Claude plugin: a local MCP server (`server.py`, Python standard library only) |
| `plugins/photo-drop/skills/setup/` | The `/photo-drop:setup` skill: Claude walks the user through setup |
| `plugins/photo-drop/setup_tool.py` | Setup helper the skill runs (also usable by hand): creates or picks the inbox, writes `config.json`, tests tokens without printing them, shows the phone's QR code |
| `android/` | The Android app (Kotlin, Jetpack Compose, CameraX) |
| `mock-phone/phone.py` | Stand-in for the Android app (needs Pillow) |

## Configuration

Each computer needs `config.json` and a `token` in the photo-drop folder:
`~/.config/photo-drop/` (or `$XDG_CONFIG_HOME/photo-drop/`), on Windows
`%APPDATA%\photo-drop\` (see the [README](README.md)). `token.txt` and `config.json.txt` are
accepted too.

When the plugin starts, it creates the folder with a placeholder `config.json`
(`your-username/photo-drop-inbox`) and an empty `token` (mode 600) if they're missing. Until
they're filled in, its tools say what to fill in. `setup_tool.py create-inbox` / `use-inbox`
write the real `config.json` over the placeholder.

The environment variables `PHOTO_DROP_CONFIG` (path to the config file) and
`PHOTO_DROP_TOKEN` (the token itself) override the files.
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
  they were deleted elsewhere) leave the strip; inbox photos the app doesn't have (sent from
  elsewhere, or before a restart) are downloaded and shown with a check mark.
- Share hands over every photo in the strip. When you come back, the app asks whether to
  clear them all; sent photos are deleted from the inbox too.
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

**QR code format** (`setup_tool.py qr` → Settings → Scan QR code): compact JSON
`{"photo-drop":1,"repo":"owner/name","tag":"inbox","token":"…"}`, plus `"api"` when
`PHOTO_DROP_API_FOR_PHONE` is set (only debug builds use it). Scanning uses Google's code scanner from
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
3. Downscale to 1600 px on the long edge. In the app this is the **Downscale to** setting
   (empty: keep full size); it applies to photos added after it changes. Photos are
   processed one at a time, and the viewer decodes them at up to 4096 px.
4. Copy the pixels into a fresh image.
5. Save as JPEG at quality 85.

Nothing from the original file (EXIF, GPS, XMP, ICC profile, thumbnail) survives.
