#!/bin/sh
# Runs the app's instrumented tests, one class at a time, on the one emulator
# adb sees, and writes each class's output to <output folder>.
#   scripts/run-instrumented-tests.sh <output folder>
# Many classes refuse an app that holds data, so the app's data is cleared
# before each: it runs on an emulator only, never on a phone. The image must
# allow `adb root` (android/app/src/androidTest/README.md). Build first:
#   ./gradlew :app:assembleDebug :app:assembleDebugAndroidTest   (from android/)
set -eu

out=${1:?usage: run-instrumented-tests.sh <output folder>}
root=$(cd "$(dirname "$0")/.." && pwd)
app=io.github.victorbonnet.enclos
apks="$root/android/app/build/outputs/apk"

if [ "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" != 1 ] && [ "$(adb shell getprop ro.boot.qemu | tr -d '\r')" != 1 ]; then
    echo "run-instrumented-tests: this is not an emulator, and the app's data would be cleared" >&2
    exit 1
fi
mkdir -p "$out"

adb root
adb wait-for-device
# The address the connected tests' bridge listens on
adb shell ip addr replace 100.127.255.254/32 dev lo
adb install -r -t "$apks/debug/app-debug.apk"
adb install -r -t "$apks/androidTest/debug/app-debug-androidTest.apk"

failed=""
for file in $(grep -rl '@Test' "$root/android/app/src/androidTest/kotlin" --include='*.kt' | sort); do
    class=$(basename "$file" .kt)
    adb shell pm clear "$app" >/dev/null
    echo "== $class"
    # am reports a failed test in its output, not in its exit code.
    adb shell am instrument -w -e class "$app.$class" "$app.test/androidx.test.runner.AndroidJUnitRunner" \
        </dev/null 2>&1 | tr -d '\r' >"$out/$class.txt" || true
    if grep -q '^OK (' "$out/$class.txt"; then
        grep '^OK (' "$out/$class.txt"
    else
        cat "$out/$class.txt"
        failed="$failed $class"
    fi
done
adb logcat -d >"$out/logcat.txt" 2>&1 || true

if [ -n "$failed" ]; then
    echo "run-instrumented-tests: failed:$failed" >&2
    exit 1
fi
