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

## Setup

### The inbox repository and access tokens

You'll need:

- A GitHub account.
- An Android phone, Android 10 or later.
- On each computer: Claude Code or the Claude desktop app (for Cowork), and Python 3. On
  Windows, install Python from the Microsoft Store: that version provides the `python3`
  command the plugin runs.
- On your first computer: the [GitHub CLI](https://cli.github.com/) (`gh`, logged in with
  `gh auth login`) and `git`. On Windows, run the commands below in Git Bash.

A setup script creates the inbox for you: a private repository named
`<your-username>/photo-drop-inbox`, which deletes old photos automatically every day.

Each phone and computer gets its own access token, so you can revoke one without touching
the others. To make one:

1. Open [GitHub → Settings → Developer settings → Fine-grained tokens → Generate new token](https://github.com/settings/personal-access-tokens/new).
2. **Token name:** what it's for, such as "photo-drop phone" or "photo-drop work laptop".
3. **Repository access:** choose **Only select repositories**, then pick `photo-drop-inbox`.
4. **Permissions → Repository permissions → Contents:** **Read and write** for a phone,
   **Read-only** for a computer.
5. Click **Generate token** and copy it. GitHub shows it only once.

Paste a token only into the file or app field it's for. Never paste one into a Claude
conversation.

If you only want **Share** to the Claude app, just install the app (see
[Set up your phone](#set-up-your-phone), step 1). Share needs nothing else.

### Set up your first computer

1. **Create the inbox:**

   ```bash
   git clone https://github.com/yahya-tamur/photo-drop
   cd photo-drop
   inbox/setup.sh
   ```

   This also creates the folder `~/.config/photo-drop/` with the inbox's details (on
   Windows, `C:\Users\<you>\.config\photo-drop\`).

2. **Make a read-only access token** and save it, alone, in a file named `token` in
   `~/.config/photo-drop/`. Make it readable only by you:

   ```bash
   chmod 600 ~/.config/photo-drop/token
   ```

3. **Install the plugin.** One install covers Claude Code and Cowork:

   ```bash
   claude plugin marketplace add yahya-tamur/photo-drop
   claude plugin install photo-drop@photo-drop
   ```

   Or add the marketplace `yahya-tamur/photo-drop` from the plugin settings in the Claude
   desktop app and install **photo-drop** there.

4. **Restart Claude** (the desktop app and any open Claude Code sessions).

### Set up your phone

1. **Install the app:** on your phone, download `photo-drop.apk` from the
   [latest release](https://github.com/yahya-tamur/photo-drop/releases/latest) and open it.
   Android asks you to allow installing apps from your browser or file manager; allow it
   for this install.
2. **Make a read-and-write access token** for the phone.
3. **Scan it in with a QR code**, on your first computer:
   1. Install a QR code drawer, once: `pip install segno` (on Windows:
      `py -m pip install segno`). On Linux or macOS, `qrencode` works too.
   2. Save the phone token in `~/.config/photo-drop/phone-token`.
   3. In a terminal (not in a Claude conversation), in the `photo-drop` folder, run:

      ```bash
      python3 inbox/phone-qr.py
      ```

   4. In the app, tap the gear at the top right, then **Scan QR code**, then **Save**.
   5. Clear the terminal and delete the `phone-token` file. The token now lives only on
      your phone, encrypted.

   Without a QR code: tap the gear and fill in **Repository** with
   `<your-username>/photo-drop-inbox` and **Access token** with the phone token, then tap
   **Save**.

### Set up other computers

1. **The plugin installs itself:** it's tied to your Claude account. If Claude doesn't show
   it, restart Claude. If it's still missing, install it as on your first computer.
2. **Create the config file.** Make this folder (on Windows, create the `.config` and
   `photo-drop` folders yourself):

   | System | Folder |
   |---|---|
   | Linux, macOS | `~/.config/photo-drop/` |
   | Windows | `C:\Users\<you>\.config\photo-drop\` |

   In it, create a file named `config.json` with these contents, with `your-username`
   replaced by your GitHub username. It should match `config.json` on your first computer.
   (If Notepad saves it as `config.json.txt`, that works too.)

   ```json
   {
     "repo": "your-username/photo-drop-inbox",
     "tag": "inbox"
   }
   ```

3. **Make a new read-only access token** for this computer and save it, alone, in a file
   named `token` in the same folder (`token.txt` works too). On Linux and macOS, run
   `chmod 600 ~/.config/photo-drop/token`.
4. **Restart Claude.**

## Usage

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
  wrong, expired, or lacks Contents: Read and write on the inbox. Make a new one and enter
  it again (see [Set up your phone](#set-up-your-phone)).
- **"Inbox not found":** check the repository name in the app's settings.
- **Claude says photo-drop is not configured:** the computer is missing `config.json` or
  `token` in its photo-drop folder.
- **Claude doesn't list the photo-drop tools:** make sure the plugin is installed and
  enabled, then restart Claude.

## More

How it works, building the app yourself, and testing: [DEVELOPMENT.md](DEVELOPMENT.md).
