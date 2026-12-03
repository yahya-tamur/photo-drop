# Photo Drop

Take a photo on your Android phone and show it to Claude in a couple of taps.

- **Share** sends the photo to the Claude app on your phone.
- **Send** makes it available to Claude Code and Cowork on your computers. Ask Claude
  "look at my latest photo" and it fetches the photo.

Before a photo leaves the app, Photo Drop removes its metadata: location, camera model, date
and everything else stored in the file. Only the pixels go to Claude, downscaled to 1600 px.

Photos sent to your computers are kept in a private GitHub repository of your own and
deleted automatically after one to two days. Copies already in a Claude conversation stay
there. There is no server to run.

## What you need

- An Android phone (Android 10 or later).
- A GitHub account.
- Claude Code or the Claude desktop app (for Cowork) on each computer.
- Python 3 on each computer.
  - **Windows:** install Python from the Microsoft Store. That version provides the
    `python3` command the plugin uses.
- For the one-time setup: one computer with the [GitHub CLI](https://cli.github.com/)
  (`gh`, logged in with `gh auth login`) and `git`.
  - **Windows:** run the setup in Git Bash.

If you only want **Share** to the Claude app, skip to step 4. The app doesn't need anything
else for that.

## Setup

### 1. Create your private inbox

On one computer:

```bash
git clone https://github.com/yahya-tamur/photo-drop
cd photo-drop
inbox/setup.sh
```

This creates the private repository `<your-username>/photo-drop-inbox`, with an automatic
daily cleanup of old photos. It also saves the inbox's details in
`~/.config/photo-drop/config.json`.

### 2. Make two access tokens

Go to [GitHub → Settings → Developer settings → Fine-grained tokens → Generate new token](https://github.com/settings/personal-access-tokens/new)
and make two tokens. For both, under **Repository access**, choose **Only select
repositories** and pick `photo-drop-inbox`. Under **Permissions → Repository permissions →
Contents**, choose:

| Token | Contents | Used by |
|---|---|---|
| Phone | Read and write | the app, to upload photos |
| Computers | Read-only | Claude, to read photos |

GitHub shows each token only once. Copy it straight into the right place (steps 3 and 5).
Never paste a token into a Claude conversation.

### 3. Set up each computer

Save the **read-only** token, alone, in a file named `token` next to `config.json`:

| System | Folder |
|---|---|
| Linux, macOS | `~/.config/photo-drop/` |
| Windows | `C:\Users\<you>\.config\photo-drop\` |

On computers other than the one from step 1, create the folder and copy `config.json` from
the first computer.

On Linux and macOS, make the token readable only by you:

```bash
chmod 600 ~/.config/photo-drop/token
```

Then install the plugin. One install covers both Claude Code and Cowork:

```bash
claude plugin marketplace add yahya-tamur/photo-drop
claude plugin install photo-drop@photo-drop
```

You can also add the marketplace `yahya-tamur/photo-drop` from the plugin settings in the
Claude desktop app, then install **photo-drop** there.

### 4. Install the app

On your phone, download `photo-drop.apk` from the
[latest release](https://github.com/yahya-tamur/photo-drop/releases/latest) and open it.
Android asks you to allow installing apps from your browser or file manager; allow it for
this install.

### 5. Connect the app to your inbox

Easiest: with a QR code. On the computer from step 1:

1. Install `qrencode`:
   - Debian or Ubuntu: `sudo apt install qrencode`
   - macOS: `brew install qrencode`
2. Save the **phone** token in `~/.config/photo-drop/phone-token`.
3. In a terminal (not in a Claude conversation), run:

   ```bash
   inbox/phone-qr.sh
   ```

4. In the app, tap the gear at the top right, then **Scan QR code**, then **Save**.
5. Clean up. The token now lives only on your phone, encrypted:

   ```bash
   clear
   rm ~/.config/photo-drop/phone-token
   ```

Or, without a QR code: in the app, tap the gear, type `<your-username>/photo-drop-inbox` as
the repository, paste the phone token, and tap **Save**.

## Using it

- Take photos with the shutter button, or tap **+** to add pictures from your files. You
  can also share images into Photo Drop from other apps.
- Tap **x** on a photo to remove it.
- **Share** opens the Claude app with the photos attached.
- **Send** uploads them. Then ask Claude Code or Cowork something like "look at the photo I
  just sent" or "I'm about to send two photos, wait for them".
- Once every photo is sent, the trash button clears the list.

The app's copies of your photos are deleted the next time it starts.

## Troubleshooting

- **"GitHub rejected the token"** or **"The token can't upload…":** the phone token is
  wrong, expired, or lacks Contents: Read and write on the inbox. Make a new one (step 2)
  and connect again (step 5).
- **"Inbox not found":** check the repository name in the app's settings.
- **Claude says photo-drop is not configured:** the computer is missing `config.json` or
  `token` (step 3).
- **Claude doesn't list the photo-drop tools:** make sure the plugin is installed and
  enabled, then restart Claude.

## More

How it works, building the app yourself, and testing: [DEVELOPMENT.md](DEVELOPMENT.md).
