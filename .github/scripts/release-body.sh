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
printf 'Download `DVPlayer-%s.apk` below and open it on your Android device to install or update.\n' "$VERSION"
printf '\nThis build is signed with this fork'"'"'s own key: if the official DV Player is installed, uninstall it first (its settings are erased).\n'
if [ -n "$COMMIT" ]; then
  printf '\nCommit: %s\n' "$COMMIT"
fi
