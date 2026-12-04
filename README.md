# Photo Drop

Take a photo on your Android phone and show it to Claude in a couple of taps.

- **Share** sends the photo to the Claude app on your phone.
- **Send** makes it available to Claude Code and Cowork on your computers. Ask Claude
  "look at my latest photo" and it fetches the photo.

Before a photo leaves the app, Photo Drop removes its metadata: location, camera model, date
and everything else stored in the file. Only the pixels go to Claude, downscaled to 1600 px
on the long edge (change this, or keep photos full size, under **Downscale to** in the app's
settings).

Photos sent to your computers wait in a private GitHub repository of your own. Claude
deletes them there as soon as it fetches them. Photos Claude never fetches stay until you
delete them in the app. Copies already in a Claude conversation stay there. There is no
server to run.

## Setup

Only want **Share** to the Claude app? Just install the app (step 3.1 under
[Setting up by hand](#setting-up-by-hand)).

You'll need:

- A GitHub account.
- An Android phone, Android 10 or later.
- On each computer: Claude Code or the Claude desktop app (for Cowork), and Python 3. On
  Windows, install Python from the Microsoft Store: that version provides the `python3`
  command the plugin runs.
- To create the inbox (once, on one computer): the [GitHub CLI](https://cli.github.com/),
  logged in with `gh auth login`.

### Setting up with Claude

1. **Install the plugin.** One install covers Claude Code and Cowork:

   ```bash
   claude plugin marketplace add yahya-tamur/photo-drop
   claude plugin install photo-drop@photo-drop
   ```

   Or add the marketplace `yahya-tamur/photo-drop` from the plugin settings in the Claude
   desktop app and install **photo-drop** there. On your other computers it installs
   itself, because it's tied to your Claude account.

2. **Restart Claude** (the desktop app and any open Claude Code sessions).

3. **In Claude Code, run `/photo-drop:setup`.** Claude creates the inbox (a private
   repository in your GitHub account) or uses the one you have, shows you how to make access
   tokens and which file to paste each into, and checks that they work. It can set up your
   phone too. Tokens go into files on your computer, never into the conversation.

Do the same on each computer, choosing your existing inbox.

### Setting up by hand

Use this if you don't use Claude Code.

Every computer and phone needs an **access token**, a password-like key that lets it into
the inbox repository and nothing else. Each gets its own, so you can revoke one without
touching the others. To make one:

1. Open [GitHub → Settings → Developer settings → Fine-grained tokens → Generate new token](https://github.com/settings/personal-access-tokens/new).
2. **Token name:** what it's for, such as "photo-drop laptop" or "photo-drop phone".
3. **Expiration:** how long it works. When it expires, make a new one.
4. **Repository access:** **Only select repositories**, then pick `photo-drop-inbox`.
5. **Permissions → Repository permissions → Contents:** **Read and write**, so the phone
   can upload and Claude can delete photos once it has them.
6. Click **Generate token** and copy it. GitHub shows it only once.

Paste a token only into the file or app field it's for, never into a Claude conversation.

**1. Install the plugin and restart Claude,** as in steps 1 and 2 above. When it starts,
it creates the **photo-drop folder** with two files to fill in, `config.json` and `token`:

- Linux and macOS: `~/.config/photo-drop/`
- Windows: `%APPDATA%\photo-drop\` (paste that into File Explorer's address bar)

(If Notepad saves a file as `config.json.txt` or `token.txt`, that works too.)

**2. Set up this computer.**

1. **The inbox.** If you don't have one yet, create it, once:

   ```bash
   git clone https://github.com/yahya-tamur/photo-drop
   cd photo-drop
   python3 plugins/photo-drop/setup_tool.py create-inbox
   ```

   This creates the private repository `photo-drop-inbox` and fills in `config.json`. On
   other computers, open `config.json` instead and replace `your-username` with your GitHub
   username.
2. **The token.** Make one for this computer and paste it into the `token` file.

**3. Set up your phone.**

1. **Install the app:** on your phone, download `photo-drop.apk` from the
   [latest release](https://github.com/yahya-tamur/photo-drop/releases/latest) and open it.
   Android asks you to allow installing apps from your browser or file manager; allow it
   for this install.
2. **Make a token** for the phone.
3. **Scan it in with a QR code.** On your computer, in the `photo-drop` folder from step 2:
   1. Install a QR code drawer, once: `pip install segno` (on Windows:
      `py -m pip install segno`). On Linux or macOS, `qrencode` works too.
   2. Save the phone token in a new file named `phone-token` in the photo-drop folder.
   3. In a terminal (not in a Claude conversation), run:

      ```bash
      python3 plugins/photo-drop/setup_tool.py qr
      ```

   4. In the app, tap the gear at the top right, then **Scan QR code**, then **Save**.
   5. Clear the terminal and delete `phone-token`. The token now lives only on your phone,
      encrypted.

   Or, without a QR code: tap the gear, enter `<your-username>/photo-drop-inbox` as the
   **Repository** and the phone token as the **Access token**, and tap **Save**.

## Usage

- Take photos, or tap **+** to add pictures from your files. You can also share images into
  Photo Drop from other apps.
- Tap a photo to see it full size, and tap its **x** to delete it. Press and hold photos to
  delete several at once.
- **Share** opens the Claude app with the photos attached. When you come back, the app asks
  whether to clear them.
- **Send** uploads them to your computers. Sent photos get a check mark and stay in the app
  until Claude fetches them: ask Claude Code or Cowork something like "look at the photo I
  just sent" or "I'm about to send two photos, wait for them". Claude takes every photo
  waiting in the inbox, and they disappear from the app.
- Deleting a sent photo in the app deletes it from the inbox too.

## Troubleshooting

- **"GitHub rejected the token"** or **"The token can't change…":** the phone token is
  wrong, expired, or lacks Contents: Read and write on the inbox. Make a new one and enter
  it again (`/photo-drop:setup` can walk you through it).
- **"Inbox not found":** check the repository name in the app's settings.
- **Claude says photo-drop isn't set up:** run `/photo-drop:setup` in Claude Code, or fill
  in `config.json` and `token` in the photo-drop folder.
- **Claude says it couldn't delete the photos:** the computer's token is read-only. Make a
  new one with Contents: Read and write.
- **Claude still uses an old token or config:** the plugin reads them once, when Claude
  first uses it. Restart Claude after changing them.
- **Claude doesn't list the photo-drop tools:** make sure the plugin is installed and
  enabled, then restart Claude.

## More

How it works, building the app yourself, and testing: [DEVELOPMENT.md](DEVELOPMENT.md).
