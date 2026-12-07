#!/usr/bin/env bash
# Cut an over-the-air update: build the debug APK, copy it into dist/, and write
# dist/version.json so the in-app updater can offer it. Run after bumping
# versionCode/versionName in app/app/build.gradle.kts, then commit and push.
#
#   scripts/release-apk.sh "Notes shown in the app's update prompt"
set -euo pipefail
cd "$(dirname "$0")/.."

NOTES="${1:-New build.}"
APK=app/app/build/outputs/apk/debug/app-debug.apk

echo "Building debug APK…"
( cd app && ./gradlew :app:assembleDebug -q )

VNAME=$(grep -E 'versionName = ' app/app/build.gradle.kts | sed -E 's/.*"([^"]+)".*/\1/')
VCODE=$(grep -E 'versionCode = ' app/app/build.gradle.kts | sed -E 's/.*= *([0-9]+).*/\1/')

mkdir -p dist
cp "$APK" dist/hi3-nettools.apk
SHA=$(shasum -a 256 dist/hi3-nettools.apk | awk '{print $1}')

cat > dist/version.json <<JSON
{
  "versionCode": $VCODE,
  "versionName": "$VNAME",
  "apk": "https://raw.githubusercontent.com/hiwebhq/hi3-nettools/main/dist/hi3-nettools.apk",
  "sha256": "$SHA",
  "notes": "$NOTES"
}
JSON

echo "Wrote dist/version.json -> v$VNAME ($VCODE)"
echo "sha256 $SHA"
echo "Now: git add dist && git commit && git push"
