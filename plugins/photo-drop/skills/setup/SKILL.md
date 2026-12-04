---
name: setup
description: Set up photo-drop on this computer, and optionally a phone - the private GitHub inbox repository, this computer's access token, and the Photo Drop Android app. Use when the user asks to set up, install, configure or fix photo-drop, or when a photo-drop tool says it isn't set up.
---

# Set up photo-drop

Walk the user through setting up photo-drop. Keep each message short: one step at a time,
then wait. Ask choices with your question tool (AskUserQuestion) when you have one.

## Tokens never enter this conversation

- Never read, print, cat, grep, copy or open `token`, `phone-token`, or their `.txt` twins.
  Only `setup_tool.py` reads them, and it never prints them.
- Never ask the user to paste a token into the chat. They paste tokens into files.
- Never run `setup_tool.py qr`: its output contains the phone token. The user runs it in their
  own terminal.
- If the user pastes something that looks like a token (`github_pat_…`, `ghp_…`) into the chat,
  tell them it's exposed: revoke it on GitHub (Settings → Developer settings → Fine-grained
  tokens), make a new one, and paste that into the file instead.

## The helper

The helper is `setup_tool.py` in the plugin's folder, two levels above this skill's base
directory: `<base directory>/../../setup_tool.py`. Run it with `python3` (on Windows, `py -3`
if `python3` doesn't work). Quote the path: it may contain spaces. Below, `TOOL` means
`python3 "<that path>"`.

Start with `TOOL status`. It prints JSON:

- `folder`: the photo-drop folder (`~/.config/photo-drop`, on Windows `%APPDATA%\photo-drop`)
- `repo`: the inbox in `config.json`, or null when it isn't set yet
- `token`, `phone_token`: `missing`, `empty` or `filled` (never the token itself), and their
  file paths in `token_file`, `phone_token_file`
- `gh_login`: the GitHub account the GitHub CLI is logged in as, or null
- `default_inbox`: when `repo` is null and gh is logged in, whether `<login>/photo-drop-inbox`
  exists

Skip steps that are already done, and say so briefly ("This computer already uses
`alice/photo-drop-inbox`").

## 1. The inbox repository

Explain in one sentence: photos wait in a private GitHub repository of the user's own until
Claude fetches them.

If `default_inbox` exists, ask "Use `<repo>`?" (Yes / Use another repository). Otherwise ask:
"Do you already have a photo-drop inbox repository?"
- **Yes**: ask for its name (`owner/name`), then `TOOL use-inbox owner/name`.
- **No, create one**: `TOOL create-inbox`. It creates the private repository
  `photo-drop-inbox` with the release that holds the photos, and writes `config.json`. It
  needs the GitHub CLI logged in (`gh_login` not null). If it isn't, tell the user to install
  it from https://cli.github.com/ and run `gh auth login` in a terminal, then continue.

If `config.json` already points at a different repository, the tool refuses; confirm with
the user before rerunning with `--replace`.

## 2. This computer's access token

Show these steps, filling in the repository name:

1. Open https://github.com/settings/personal-access-tokens/new
2. **Token name:** something like "photo-drop laptop".
3. **Expiration:** your choice. When it expires, make a new one the same way.
4. **Repository access:** Only select repositories → `<repo>`.
5. **Permissions → Repository permissions → Contents:** Read and write (so Claude can delete
   photos once it has them).
6. **Generate token**, copy it, paste it into `<token_file>`, and save. (The file already
   exists and is empty.)

Then ask the user to tell you when it's saved. Run `TOOL check-token --write`. It checks the
token can see the inbox, then uploads and deletes a tiny test file. On failure, show the
tool's message and help fix the token; rerun the check after.

Once it passes, photo-drop works on this computer; no restart is needed.

## 3. A phone (optional)

Ask: "Set up a phone too?" (Yes / Not now). If the phone already has Photo Drop set up,
there's nothing to do.

1. **Install the app:** on the phone, download `photo-drop.apk` from
   https://github.com/yahya-tamur/photo-drop/releases/latest and open it. Android asks to
   allow installing apps from the browser or file manager; allow it for this install.
2. **Make a token for the phone,** with the same steps as in 2 but named for the phone
   ("photo-drop phone"). Run `TOOL phone-token-file`: it creates an empty file and prints its
   path. Ask the user to paste the phone token there and save, then run
   `TOOL check-phone-token`.
3. **The QR code.** It needs `segno` (`pip install segno`; on Windows `py -m pip install segno`)
   or, on Linux and macOS, the `qrencode` command. Give the user the exact command to run in
   **another terminal, not here**: `python3 "<path to setup_tool.py>" qr`. In the app: the
   gear at the top right → **Scan QR code** → **Save**. Then they should clear that terminal.
   Without a QR code, they can type the repository and the phone token into the app's
   settings instead.
4. Ask: "Delete the phone token from this computer? It's saved on the phone now." (Yes / No)
   On yes, `TOOL delete-phone-token`.

## 4. Done

Say what's set up, and how to use it: take photos or tap **+** in the app, tap **Send**, then
ask Claude something like "look at the photo I just sent". Other computers: install the
plugin (it may install itself, since it's tied to the Claude account) and run this setup
again there, choosing the existing inbox in step 1.
