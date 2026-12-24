#!/bin/bash
# Publishes a built APK as a release the app can update itself from.
# Usage: tools/publish-update.sh <owner/repo> <apk> [notes]   (needs an authenticated gh)
# The release is tagged v<versionCode>: raise versionCode in app/build.gradle.kts before every release build.
set -euo pipefail
repo="$1"; apk="$2"; notes="${3:-}"
code=$(grep -m1 -E 'versionCode = [0-9]+' app/build.gradle.kts | grep -oE '[0-9]+')
name=$(grep -m1 'versionName = ' app/build.gradle.kts | cut -d'"' -f2)
gh release create "v$code" "$apk#bluedeck.apk" --repo "$repo" --title "BlueDeck $name ($code)" --notes "$notes"
