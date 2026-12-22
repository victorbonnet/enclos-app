#!/bin/sh
# Runs the app's instrumented tests, one class at a time, on the one emulator
# adb sees, and writes each class's output to <output folder>.
#   scripts/run-instrumented-tests.sh <output folder>
# Many classes refuse an app that holds data, so the app's data is cleared
# before each: it runs on an emulator only, never on a phone. The image must
# allow `adb root` (android/app/src/androidTest/README.md). Build first:
#   ./gradlew :app:assembleDebug :app:assembleDebugAndroidTest   (from android/)
set -eu
exec 3>&2
unset transport

out=${1:?usage: run-instrumented-tests.sh <output folder>}
root=$(cd "$(dirname "$0")/.." && pwd)
app=io.github.victorbonnet.enclos
apks="$root/android/app/build/outputs/apk"

refuse() {
    echo "run-instrumented-tests: cannot verify the same emulator, refusing further device operations" >&3
    exit 1
}

serial=$(adb get-serialno) || refuse
case "$serial" in
    emulator-*) port=${serial#emulator-} ;;
    *) echo "run-instrumented-tests: this is not an emulator, and the app's data would be cleared" >&3; exit 1 ;;
esac
case "$port" in ''|*[!0-9]*) refuse ;; esac

target() {
    if [ -n "${transport:-}" ]; then
        adb -t "$transport" "$@"
    else
        adb -s "$serial" "$@"
    fi
}

# A port can be reused by a different emulator. The kernel boot ID must remain
# stable; after root reconnects, pin to adb's per-connection transport ID.
identity() {
    current=$(target get-serialno) || return 1
    [ "$current" = "$serial" ] || return 1
    qemu=$(target shell getprop ro.kernel.qemu) || return 1
    if [ "$qemu" != 1 ]; then
        qemu=$(target shell getprop ro.boot.qemu) || return 1
        [ "$qemu" = 1 ] || return 1
    fi
    target shell cat /proc/sys/kernel/random/boot_id
}

boot=$(identity) || refuse
[ -n "$boot" ] || refuse
# The check and the command are separate adb calls, so this is not atomic:
# after root, the transport pin is what keeps a replacement from receiving it.
checked_adb() {
    observed=$(identity) || refuse
    [ "$observed" = "$boot" ] || refuse
    target "$@"
}

mkdir -p "$out"
checked_adb root
# Allow adbd to reconnect only on the original serial, with a bounded wait.
remaining=30
while ! target get-state 2>/dev/null | grep -qx device; do
    [ "$remaining" -gt 0 ] || refuse
    remaining=$((remaining - 1))
    sleep 1
done
transport=$(adb devices -l | awk -v serial="$serial" '
    $1 == serial && $2 == "device" {
        count++
        for (i = 3; i <= NF; i++) if ($i ~ /^transport_id:/) { split($i, id, ":"); value = id[2] }
    }
    END { if (count == 1 && value != "") print value; else exit 1 }
') || refuse
observed=$(identity) || refuse
[ "$observed" = "$boot" ] || refuse
# The address the connected tests' bridge listens on
checked_adb shell ip addr replace 100.127.255.254/32 dev lo
checked_adb install -r -t "$apks/debug/app-debug.apk"
checked_adb install -r -t "$apks/androidTest/debug/app-debug-androidTest.apk"

failed=""
for file in $(grep -rl '@Test' "$root/android/app/src/androidTest/kotlin" --include='*.kt' | sort); do
    class=$(basename "$file" .kt)
    checked_adb shell pm clear "$app" >/dev/null
    echo "== $class"
    # am reports a failed test in its output, not in its exit code.
    if ! checked_adb shell am instrument -w -e class "$app.$class" "$app.test/androidx.test.runner.AndroidJUnitRunner" \
        </dev/null >"$out/$class.txt" 2>&1; then
        cat "$out/$class.txt"
        failed="$failed $class"
        continue
    fi
    if grep -q '^OK (' "$out/$class.txt"; then
        grep '^OK (' "$out/$class.txt"
    else
        cat "$out/$class.txt"
        failed="$failed $class"
    fi
done
checked_adb logcat -d >"$out/logcat.txt" 2>&1 || true

if [ -n "$failed" ]; then
    echo "run-instrumented-tests: failed:$failed" >&2
    exit 1
fi
