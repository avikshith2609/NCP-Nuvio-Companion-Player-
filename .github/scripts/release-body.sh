#!/bin/sh
# Text of a release on the Releases page: what's new (RELEASE_NOTES.md) and how to install.
# Usage: release-body.sh VERSION [COMMIT]
set -e
VERSION="$1"
COMMIT="$2"
if [ -s RELEASE_NOTES.md ]; then
  cat RELEASE_NOTES.md
  printf '\n---\n\n'
fi
printf 'Download `PrismPlayer-%s.apk` below and open it to install or update. **It'"'"'s the same file for every device:** Android phones and tablets, and Android TV, Google TV and Fire TV (on a TV, enter `https://github.com/avikshith2609/NCP-Nuvio-Companion-Player-/releases/latest/download/PrismPlayer.apk` in the Downloader app, which always gets the newest version, or send it with *Send files to TV*). Prism Player switches to its TV layout by itself on a TV.\n' "$VERSION"
printf '\nThis build is signed with this fork'"'"'s own key: if the official DV Player is installed, uninstall it first (its settings are erased).\n'
if [ -n "$COMMIT" ]; then
  printf '\nCommit: %s\n' "$COMMIT"
fi
