#!/usr/bin/env bash
# Installs the app on the connected emulator, runs the on-device tests, then tries the release build.
# Usage: device-tests.sh <folder with APKs>. Results go to ./device-results.
set -euo pipefail
apks=$1
results=device-results
package=io.github.crossbowcraft13.openvoice
mkdir -p "$results"

adb install -r "$(find "$apks" -name '*androidTest*.apk' | head -1)"
adb install -r "$(find "$apks" -name 'app-debug.apk' | head -1)"
if [ -f test.gguf ]; then
    adb push test.gguf /data/local/tmp/openvoice-test.gguf
    adb shell chmod 644 /data/local/tmp/openvoice-test.gguf
fi
adb logcat -c || true
adb shell am instrument -w "$package.debug.test/androidx.test.runner.AndroidJUnitRunner" | tee "$results/tests.txt"
adb logcat -d > "$results/logcat.txt" || true
adb root && sleep 3 && adb wait-for-device || true
adb pull "/sdcard/Android/data/$package.debug/files/screenshots" "$results/" || true

# The release build goes through R8, which can break what works in a debug build.
screen() { adb exec-out uiautomator dump /dev/tty; }
wait_for() {
    for _ in $(seq 30); do
        if screen | grep -q "$1"; then return 0; fi
        sleep 2
    done
    echo "The release build never showed: $1"
    screen
    return 1
}
tap() { # Taps the middle of the element with the text $1.
    local box
    box=$(screen | grep -o "text=\"$1\"[^>]*bounds=\"[^\"]*\"" | head -1 | grep -o '[0-9]*,[0-9]*' | tr ',\n' '  ')
    read -r x1 y1 x2 y2 <<< "$box"
    adb shell input tap $(((x1 + x2) / 2)) $(((y1 + y2) / 2))
}
adb install -r "$(find "$apks" -name 'app-release*.apk' | head -1)"
adb shell pm grant "$package" android.permission.RECORD_AUDIO
adb shell am start -W -n "$package/.ui.MainActivity"
wait_for "Start using OpenVoice"
tap "Start using OpenVoice"
# This line shows only after all speech models have loaded.
wait_for "or tap to speak"
tap "Or type here"
adb shell input text "what%sis%s15%stimes%s4"
adb shell input keyevent 66
wait_for "That&apos;s 60\\|That's 60"
adb exec-out screencap -p > "$results/release.png"
echo "The release build works."

# TEMP: small previews in the log
pip install -q pillow --break-system-packages || true
python3 - <<'PY' || true
import base64, glob, io
from PIL import Image
for f in glob.glob('device-results/**/*.png', recursive=True):
    i = Image.open(f).convert('RGB'); i.thumbnail((540, 1200)); b = io.BytesIO(); i.save(b, 'JPEG', quality=60)
    print('PREVIEW', f, base64.b64encode(b.getvalue()).decode())
PY
grep -E 'I OpenVoice|E OpenVoice|W OpenVoice|FATAL|AndroidRuntime: ' device-results/logcat.txt | head -60 || true
grep -q '^OK (' "$results/tests.txt"
