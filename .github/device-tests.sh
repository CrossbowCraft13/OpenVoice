#!/usr/bin/env bash
# Installs the debug app and its tests on the connected device and runs them.
# Usage: device-tests.sh <folder with APKs>. Results go to ./device-results.
set -euo pipefail
apks=$1
results=device-results
package=io.github.crossbowcraft13.openvoice.debug
mkdir -p "$results"

adb install -r -g "$(find "$apks" -name '*androidTest*.apk' | head -1)"
adb install -r "$(find "$apks" -name 'app-debug.apk' | head -1)"
if [ -f test.gguf ]; then
    adb shell mkdir -p "/sdcard/Android/data/$package/files/models"
    adb push test.gguf "/sdcard/Android/data/$package/files/models/test.gguf"
fi
adb logcat -c || true
adb shell am instrument -w -r "$package.test/androidx.test.runner.AndroidJUnitRunner" | tee "$results/tests.txt"
adb logcat -d > "$results/logcat.txt" || true
adb pull "/sdcard/Android/data/$package/files/screenshots" "$results/" || true

grep -q '^OK (' "$results/tests.txt"
