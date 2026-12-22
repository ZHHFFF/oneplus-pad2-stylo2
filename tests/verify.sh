#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
bt="$ANDROID_HOME/build-tools/36.0.0"
zip=build/CaihongPen-v0.26-oppo3.zip
unzip -tq "$zip"
for f in Stylo2.apk penpointer.jar; do unzip -p "$zip" "$f" | cmp - "build/$f"; done
unzip -p "$zip" module.prop | grep -x 'id=caihong_pen_lab'
if unzip -p "$zip" module.prop | grep -i updateJson; then exit 1; fi
if unzip -Z1 "$zip" | grep -Ei 'jks|keystore|password|\.pem|\.key|\.p12'; then exit 1; fi
unzip -tq build/penpointer.jar
unzip -p build/penpointer.jar classes.dex | strings | grep -F 'OPPO Pencil 2 Pro'
"$bt/apksigner" verify --verbose --print-certs build/Stylo2.apk
"$bt/aapt" dump badging build/Stylo2.apk | grep "^package: name='io.github.zhhfff.caihongpen'"
sha256sum "$zip" build/Stylo2.apk build/penpointer.jar
unzip -p "$zip" module.prop | grep -x 'versionCode=28'
"$bt/aapt" dump badging build/Stylo2.apk | grep "versionCode='28' versionName='0.26-oppo3'"
"$bt/dexdump" build/penpointer.jar | grep 'Class descriptor.*helper/PenNodes;'
unzip -p "$zip" stylus-bridge.sh | grep -F 'helper.PenPointer >'
