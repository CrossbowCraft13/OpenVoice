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
# Background apps need Shizuku. On these versions it is started the way its own instructions say.
if [ "$(adb shell getprop ro.build.version.sdk | tr -d '\r')" -ge 34 ]; then
    curl -fsSL --retry 3 -o shizuku.apk https://github.com/RikkaApps/Shizuku/releases/download/v13.6.0/shizuku-v13.6.0.r1086.2650830c-release.apk
    echo "6e273ab0e991c4e79bc8b1bbb9b9dd739ccac1a8712a541a214078886b7b790f  shizuku.apk" | sha256sum -c
    adb install -r shizuku.apk
    # Granted before it starts, because it reads the permissions then.
    adb shell pm grant "$package.debug" moe.shizuku.manager.permission.API_V23
    folder=$(adb shell pm path moe.shizuku.privileged.api | head -1 | tr -d '\r' | sed 's/^package://; s/base.apk$//')
    adb shell "${folder}lib/x86_64/libshizuku.so"
fi
if [ -f test.gguf ]; then
    adb push test.gguf /data/local/tmp/openvoice-test.gguf
    adb shell chmod 644 /data/local/tmp/openvoice-test.gguf
fi
# Slow emulators show "Pixel Launcher isn't responding" on top of the app under test.
# Android rereads this setting only when its configuration changes, so switch dark mode on and off.
adb shell settings put global hide_error_dialogs 1
adb shell cmd uimode night yes
adb shell cmd uimode night no
# Restarting the launcher closes a dialog that is already up.
adb shell am force-stop com.google.android.apps.nexuslauncher
adb shell input keyevent KEYCODE_HOME
sleep 10
adb shell dumpsys activity | grep -i mShowDialogs || true
adb logcat -c || true
adb shell am instrument -w "$package.debug.test/androidx.test.runner.AndroidJUnitRunner" | tee "$results/tests.txt"
adb logcat -d > "$results/logcat.txt" || true
# What the app itself had to say, so that a failure can be understood from the CI log alone.
grep -E " OpenVoice *:" "$results/logcat.txt" | tail -80 || true
# One test sets a real timer for five minutes. When it rings, its alert covers the buttons tapped below.
for clock in com.google.android.deskclock com.android.deskclock; do adb shell pm clear "$clock" || true; done
# Switching to root restarts the connection, whether or not the command reports success.
adb root || true
sleep 3
for _ in $(seq 30); do
    if timeout 10 adb shell true; then break; fi
    sleep 2
done
adb pull "/sdcard/Android/data/$package.debug/files/screenshots" "$results/" || true

# The release build goes through R8, which can break what works in a debug build.
screen() { adb exec-out uiautomator dump /dev/tty; }
wait_for() {
    for _ in $(seq 30); do
        if screen | grep -q "$1"; then return 0; fi
        sleep 2
    done
    echo "The screen never showed: $1"
    screen
    adb exec-out screencap -p > "$results/never-showed.png"
    # What the app, the installer and the activity manager did in the meantime.
    adb logcat -d | grep -iE 'OpenVoice|PackageInstaller|ActivityTaskManager|AndroidRuntime' | grep -v ' at ' | tail -80 | cut -c1-300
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
# A busy emulator can lose a tap on a window that has only just opened, so check that this one worked.
for _ in 1 2 3 4 5; do
    tap "Start using OpenVoice"
    sleep 3
    if ! screen | grep -q "Start using OpenVoice"; then break; fi
done
# This line shows only after all speech models have loaded.
wait_for "or tap to speak"
tap "Or type here"
adb shell input text "what%sis%s15%stimes%s4"
adb shell input keyevent 66
wait_for "That&apos;s 60\\|That's 60"
adb exec-out screencap -p > "$results/release.png"
echo "The release build works."

# Update the debug app the way a phone would, from a local server in place of GitHub.
debug=$package.debug
next=$(find "$apks" -name next.apk | head -1)
feed=$(mktemp -d)
cp "$next" "$feed/next.apk"
cat > "$feed/latest.json" <<JSON
{"tag_name": "v99.0.0", "assets": [{"name": "next.apk", "size": $(stat -c %s "$next"),
 "digest": "sha256:$(sha256sum "$next" | cut -d' ' -f1)", "browser_download_url": "http://127.0.0.1:8099/next.apk"}]}
JSON
python3 -m http.server 8099 --bind 127.0.0.1 --directory "$feed" > "$results/feed.txt" 2>&1 &
server=$!
trap 'kill $server' EXIT
adb reverse tcp:8099 tcp:8099
version() { adb shell dumpsys package "$debug" | grep -m1 -o 'versionName=.*' | tr -d '\r'; }
updated() {
    for _ in $(seq 60); do
        if [ "$(version)" = versionName=99.0.0 ]; then return 0; fi
        sleep 2
    done
    echo "Still at $(version)"
    adb exec-out screencap -p > "$results/update-failed.png"
    adb logcat -d | grep -iE 'OpenVoice|PackageInstaller' | tail -40
    return 1
}
adb shell appops set "$debug" REQUEST_INSTALL_PACKAGES allow
adb shell pm grant "$debug" android.permission.RECORD_AUDIO
adb shell pm grant "$debug" android.permission.POST_NOTIFICATIONS || true
adb shell am start -W -n "$debug/$package.ui.MainActivity"
if screen | grep -q "Start using OpenVoice"; then tap "Start using OpenVoice"; fi
if [ "$(adb shell getprop ro.build.version.sdk | tr -d '\r')" -ge 31 ]; then
    # Nobody touches the phone: Android runs the two background jobs.
    adb shell input keyevent KEYCODE_HOME
    sleep 3
    adb shell cmd jobscheduler run -f "$debug" 1
    for _ in $(seq 60); do
        if adb shell cmd jobscheduler run -f "$debug" 2 | grep -q Running; then break; fi
        sleep 2
    done
    updated
else
    # Older Android always asks. The user starts it from the home screen.
    adb shell cmd jobscheduler run -f "$debug" 1
    wait_for "Install 99.0.0"
    adb exec-out screencap -p > "$results/update-banner.png"
    tap "Install 99.0.0"
    wait_for 'package="com.[a-z.]*packageinstaller"'
    for label in Install INSTALL Update UPDATE; do
        if screen | grep -q "text=\"$label\""; then tap "$label"; break; fi
    done
    updated
fi
for _ in $(seq 30); do
    if adb shell dumpsys notification --noredact | grep "OpenVoice was updated to 99.0.0" > /dev/null; then break; fi
    sleep 1
done
adb shell dumpsys notification --noredact | grep "OpenVoice was updated to 99.0.0" > /dev/null
adb shell cmd statusbar expand-notifications
sleep 2
adb exec-out screencap -p > "$results/update-done.png"
echo "The app updated itself."

grep -q '^OK (' "$results/tests.txt"
