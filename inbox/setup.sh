#!/usr/bin/env bash
# Create (or update) the private photo inbox repository.
#
#   inbox/setup.sh [repo-name]          default name: photo-drop-inbox
#
# Needs `gh` logged in to your account. Safe to run again: it creates what is
# missing and updates the cleanup workflow if it changed.
#
# What it does:
#   1. creates a PRIVATE repo <you>/<repo-name> with a README
#   2. installs inbox/cleanup.yml as .github/workflows/cleanup.yml
#      (pushed over git, so the gh token doesn't need the `workflow` scope)
#   3. creates and publishes the release tagged `inbox` that holds the photos
#   4. writes ~/.config/photo-drop/config.json if it doesn't exist yet
set -euo pipefail

here=$(cd "$(dirname "$0")" && pwd)
name=${1:-photo-drop-inbox}
owner=$(gh api user --jq .login)
repo="$owner/$name"
tag=inbox

if gh repo view "$repo" >/dev/null 2>&1; then
  echo "✔ $repo exists"
  [ "$(gh repo view "$repo" --json visibility --jq .visibility)" = PRIVATE ] \
    || { echo "✘ $repo is not private. Refusing to continue." >&2; exit 1; }
else
  gh repo create "$repo" --private --add-readme \
    --description "Private photo inbox for photo-drop. Photos are release assets, deleted once Claude fetches them." >/dev/null
  echo "✔ created private repo $repo"
fi

# Install or update the cleanup workflow.
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
for _ in 1 2 3 4 5; do gh repo clone "$repo" "$tmp/inbox" -- -q 2>/dev/null && break; sleep 2; done
mkdir -p "$tmp/inbox/.github/workflows"
if cmp -s "$here/cleanup.yml" "$tmp/inbox/.github/workflows/cleanup.yml"; then
  echo "✔ cleanup workflow up to date"
else
  cp "$here/cleanup.yml" "$tmp/inbox/.github/workflows/cleanup.yml"
  git -C "$tmp/inbox" add .github/workflows/cleanup.yml
  git -C "$tmp/inbox" commit -qm "Install photo cleanup workflow"
  git -C "$tmp/inbox" push -q
  echo "✔ installed cleanup workflow"
fi

# The release that holds the photos. Published (not draft) so the devices' tokens can see it.
if gh release view "$tag" --repo "$repo" >/dev/null 2>&1; then
  echo "✔ release '$tag' exists"
else
  gh release create "$tag" --repo "$repo" --title "Photo inbox" \
    --notes "Photos uploaded from the phone. Claude deletes each one once it fetches it; the cleanup workflow removes the rest." >/dev/null
  echo "✔ created release '$tag'"
fi
release_id=$(gh api "repos/$repo/releases/tags/$tag" --jq .id)

cfg_dir="${XDG_CONFIG_HOME:-$HOME/.config}/photo-drop"
mkdir -p "$cfg_dir"
chmod 700 "$cfg_dir"
if [ -e "$cfg_dir/config.json" ]; then
  echo "✔ $cfg_dir/config.json exists (left unchanged)"
else
  printf '{\n  "repo": "%s",\n  "tag": "%s"\n}\n' "$repo" "$tag" >"$cfg_dir/config.json"
  echo "✔ wrote $cfg_dir/config.json"
fi

cat <<EOF

Inbox ready: $repo, release '$tag' (id $release_id).

Next, make an access token for each device (see the README) at
https://github.com/settings/personal-access-tokens/new, with access to $repo only:

  this computer   Contents: Read and write   → save as $cfg_dir/token (chmod 600)
  your phone      Contents: Read and write   → scan in with inbox/phone-qr.py
EOF
