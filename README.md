# Photo Drop

Take a photo on your Android phone and show it to Claude in a couple of taps.

- **Share** sends the photo to the Claude app on your phone.
- **Send** makes it available to Claude Code and Cowork on your computers. Ask Claude
  "look at my latest photo" and it fetches the photo.

Before a photo leaves the app, Photo Drop removes its metadata: location, camera model, date
and everything else stored in the file. Only the pixels go to Claude, downscaled to 1600 px.

Photos sent to your computers wait in a private GitHub repository of your own. Claude
deletes them there as soon as it fetches them; photos Claude never fetches are deleted
automatically, normally 6 to 12 hours after upload (GitHub sometimes runs this hours late).
Copies already in a Claude conversation stay there. There is no server to run.

> [!IMPORTANT]
> **This uses GitHub Actions minutes from your own GitHub account.** The automatic deletion
> is a GitHub Actions workflow in your inbox repository. By default it runs every 6 hours,
> about **120 minutes a month**: each run takes seconds, but GitHub bills at least a minute.
> GitHub Free includes 2,000 minutes a month, shared by all your private repositories. To
> use fewer, see [Changing how long photos are kept](#changing-how-long-photos-are-kept).

## Setup

Only want **Share** to the Claude app? Just install the app (step 2.1).

You'll need:

- A GitHub account.
- An Android phone, Android 10 or later.
- On each computer: Claude Code or the Claude desktop app (for Cowork), and Python 3. On
  Windows, install Python from the Microsoft Store: that version provides the `python3`
  command the plugin runs.
- For step 1: the [GitHub CLI](https://cli.github.com/) (`gh`, logged in with
  `gh auth login`) and `git`. On Windows, run step 1's commands in Git Bash.

### 1. Set up a computer

1. **Create the inbox,** a new private repository in your GitHub account named
   `photo-drop-inbox`, with the workflow that deletes old photos:

   ```bash
   git clone https://github.com/yahya-tamur/photo-drop
   cd photo-drop
   inbox/setup.sh
   ```

   This also creates the folder `~/.config/photo-drop/` (on Windows,
   `C:\Users\<you>\.config\photo-drop\`) with the inbox's details in `config.json`.

2. **Make an access token** for this computer. Each phone and computer gets its own
   token, so you can revoke one without touching the others.
   1. Open [GitHub → Settings → Developer settings → Fine-grained tokens → Generate new token](https://github.com/settings/personal-access-tokens/new).
   2. **Token name:** what it's for, such as "photo-drop laptop" or "photo-drop phone".
   3. **Expiration:** how long it works. When it expires, make a new one.
   4. **Repository access:** **Only select repositories**, then pick `photo-drop-inbox`.
   5. **Permissions → Repository permissions → Contents:** **Read and write**, so Claude
      can delete photos once it has them.
   6. Click **Generate token** and copy it. GitHub shows it only once.
   7. Paste it into a new file named `token` in `~/.config/photo-drop/`. On Linux and
      macOS, make it readable only by you: `chmod 600 ~/.config/photo-drop/token`

   Paste a token only into the file or app field it's for, never into a Claude conversation.

3. **Install the plugin.** One install covers Claude Code and Cowork:

   ```bash
   claude plugin marketplace add yahya-tamur/photo-drop
   claude plugin install photo-drop@photo-drop
   ```

   Or add the marketplace `yahya-tamur/photo-drop` from the plugin settings in the Claude
   desktop app and install **photo-drop** there.

4. **Restart Claude** (the desktop app and any open Claude Code sessions).

### 2. Set up your phone

1. **Install the app:** on your phone, download `photo-drop.apk` from the
   [latest release](https://github.com/yahya-tamur/photo-drop/releases/latest) and open it.
   Android asks you to allow installing apps from your browser or file manager; allow it
   for this install.
2. **Make an access token** for the phone, as in step 1.2.
3. **Scan it in with a QR code.** On your computer:
   1. Install a QR code drawer, once: `pip install segno` (on Windows:
      `py -m pip install segno`). On Linux or macOS, `qrencode` works too.
   2. Save the phone token in `~/.config/photo-drop/phone-token`.
   3. In a terminal (not in a Claude conversation), in the `photo-drop` folder, run:

      ```bash
      python3 inbox/phone-qr.py
      ```

   4. In the app, tap the gear at the top right, then **Scan QR code**, then **Save**.
   5. Clear the terminal and delete `phone-token`. The token now lives only on your phone,
      encrypted.

   Or, without a QR code: tap the gear, enter `<your-username>/photo-drop-inbox` as the
   **Repository** and the phone token as the **Access token**, and tap **Save**.

### 3. Set up other computers

1. **The plugin installs itself,** because it's tied to your Claude account. If Claude
   doesn't show it, restart Claude.
2. **Copy `config.json`** from the first computer into `~/.config/photo-drop/` (on Windows,
   create `C:\Users\<you>\.config\photo-drop\` yourself), or create it there with these
   contents, using your GitHub username:

   ```json
   {
     "repo": "your-username/photo-drop-inbox",
     "tag": "inbox"
   }
   ```

3. **Make a new access token** for this computer and save it as `token` in the same
   folder, as in step 1.2.

(If Notepad saves a file as `config.json.txt` or `token.txt`, that works too.)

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
  it again (step 2).
- **"Inbox not found":** check the repository name in the app's settings.
- **Claude says photo-drop is not configured:** the computer is missing `config.json` or
  `token` in its photo-drop folder (steps 1 and 3).
- **Claude says it couldn't delete the photos:** the computer's token is read-only. Make a
  new one with Contents: Read and write (step 1.2).
- **Claude still uses an old token or config:** the plugin reads them once, when Claude
  first uses it. Restart Claude after changing them.
- **Claude doesn't list the photo-drop tools:** make sure the plugin is installed and
  enabled, then restart Claude.

## Changing how long photos are kept

Two settings at the top of [`inbox/cleanup.yml`](inbox/cleanup.yml) control the cleanup:

- **`cron`:** how often it runs. Default `"41 */6 * * *"`, every 6 hours.
- **`MAX_AGE_HOURS`:** how old a photo must be before it's deleted. Default `6`.

A photo is kept for at least `MAX_AGE_HOURS`, and at most that plus the time between runs.
Each run costs about one Actions minute:

| Runs | `cron` | Actions minutes a month |
|---|---|---|
| Every hour | `"41 * * * *"` | ~720 |
| Every 6 hours (default) | `"41 */6 * * *"` | ~120 |
| Every 12 hours | `"41 */12 * * *"` | ~60 |
| Once a day | `"41 9 * * *"` | ~30 |

After editing the file, run `inbox/setup.sh` again to install it in your inbox repository.

## More

How it works, building the app yourself, and testing: [DEVELOPMENT.md](DEVELOPMENT.md).
