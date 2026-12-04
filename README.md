# Photo Drop

Take a photo on your Android phone and show it to Claude in a couple of taps.

- **Share** sends the photo to the Claude app on your phone.
- **Send** makes it available to Claude Code and Cowork on your computers. Ask Claude
  "look at my latest photo" and it fetches the photo.

Before a photo leaves the app, Photo Drop removes its metadata: location, camera model, date
and everything else stored in the file. Only the pixels go to Claude, downscaled to 1600 px.

Photos sent to your computers are kept in a private GitHub repository of your own and
deleted automatically 6 to 12 hours after upload. Copies already in a Claude conversation
stay there. There is no server to run.

> [!IMPORTANT]
> **This uses GitHub Actions minutes from your own GitHub account.** The automatic
> deletion is a GitHub Actions workflow in your private inbox repository. By default it
> runs every 6 hours, which uses about **120 Actions minutes a month** (each run takes a
> few seconds but GitHub bills at least one minute per run). GitHub Free includes 2,000
> minutes a month for private repositories, shared by all your private repos; beyond your
> plan's allowance, GitHub charges for minutes or stops running workflows, depending on
> your spending limit. To run it less often, see
> [Changing how long photos are kept](#changing-how-long-photos-are-kept).

## Setup

### Before you start

You'll need:

- A GitHub account.
- An Android phone, Android 10 or later.
- On each computer: Claude Code or the Claude desktop app (for Cowork), and Python 3. On
  Windows, install Python from the Microsoft Store: that version provides the `python3`
  command the plugin runs.
- For step 1: the [GitHub CLI](https://cli.github.com/) (`gh`, logged in with
  `gh auth login`) and `git`. On Windows, run its commands in Git Bash.

Each phone and computer gets its own **access token**, so you can revoke one without
touching the others. To make one:

1. Open [GitHub → Settings → Developer settings → Fine-grained tokens → Generate new token](https://github.com/settings/personal-access-tokens/new).
2. **Token name:** what it's for, such as "photo-drop phone" or "photo-drop work laptop".
3. **Repository access:** choose **Only select repositories**, then pick `photo-drop-inbox`.
4. **Permissions → Repository permissions → Contents:** **Read and write** for a phone,
   **Read-only** for a computer.
5. Click **Generate token** and copy it. GitHub shows it only once.

Paste a token only into the file or app field it's for, never into a Claude conversation.

Only want **Share** to the Claude app? Just install the app (step 2.1).

### 1. Set up a computer

1. **Create the inbox.** This creates a new **private repository in your GitHub account**,
   `photo-drop-inbox`, with a GitHub Actions workflow that deletes old photos every 6
   hours (about 120 of your account's Actions minutes a month):

   ```bash
   git clone https://github.com/yahya-tamur/photo-drop
   cd photo-drop
   inbox/setup.sh
   ```

   It also creates the folder `~/.config/photo-drop/` (on Windows,
   `C:\Users\<you>\.config\photo-drop\`) with the inbox's details in `config.json`.

2. **Make a read-only access token** and paste it into a new file named `token` in that
   folder. On Linux and macOS, make it readable only by you:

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

### 2. Set up your phone

1. **Install the app:** on your phone, download `photo-drop.apk` from the
   [latest release](https://github.com/yahya-tamur/photo-drop/releases/latest) and open it.
   Android asks you to allow installing apps from your browser or file manager; allow it
   for this install.
2. **Make a read-and-write access token** for the phone.
3. **Scan it in with a QR code**, on your computer:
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
2. **Create the config file.** Make the folder `~/.config/photo-drop/` (on Windows, create
   `C:\Users\<you>\.config\photo-drop\` yourself). In it, create `config.json` with these
   contents, replacing `your-username` with your GitHub username:

   ```json
   {
     "repo": "your-username/photo-drop-inbox",
     "tag": "inbox"
   }
   ```

   It should match the `config.json` from step 1.1. (If Notepad saves it as
   `config.json.txt`, that works too.)

3. **Make a new read-only access token** and paste it into a new file named `token` in the
   same folder (`token.txt` works too). On Linux and macOS, run
   `chmod 600 ~/.config/photo-drop/token` so only you can read it.

## Usage

- Take photos, or tap **+** to add pictures from your files. You can also share images into
  Photo Drop from other apps.
- Tap a photo to see it full size, and tap its **x** to delete it. Press and hold photos to
  delete several at once.
- **Share** opens the Claude app with the photos attached. **Send** uploads them; then ask
  Claude Code or Cowork something like "look at the photo I just sent" or "I'm about to
  send two photos, wait for them".
- After sending or sharing, the app asks whether to keep the photos.

## Troubleshooting

- **"GitHub rejected the token"** or **"The token can't upload…":** the phone token is
  wrong, expired, or lacks Contents: Read and write on the inbox. Make a new one and enter
  it again (step 2).
- **"Inbox not found":** check the repository name in the app's settings.
- **Claude says photo-drop is not configured:** the computer is missing `config.json` or
  `token` in its photo-drop folder (steps 1 and 3).
- **Replaced a computer's token, but Claude still uses the old one:** the plugin reads
  `config.json` and `token` once, when Claude first uses it. Restart Claude after changing
  them.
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
