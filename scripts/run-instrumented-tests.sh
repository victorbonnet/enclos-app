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

# Every device command goes to adb's transport ID, which names one connection:
# a device that takes the serial later comes on a new transport ID. The serial
# alone could reach it.
target() {
    adb -t "$transport" "$@"
}

# The transport ID of the serial's one connection, when it is a ready device.
listed() {
    adb devices -l | awk -v serial="$serial" '
        $1 == serial {
            count++; state = $2; value = ""
            for (i = 3; i <= NF; i++) if ($i ~ /^transport_id:/) { split($i, id, ":"); value = id[2] }
        }
        END { if (count == 1 && state == "device" && value ~ /^[0-9]+$/) print value; else exit 1 }
    '
}

# A port can be reused by a different emulator. The kernel boot ID must remain
# stable across the connections the script uses.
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

transport=$(listed) || refuse
boot=$(identity) || refuse
[ -n "$boot" ] || refuse
# The check and the command are separate adb calls, so this is not atomic: the
# transport ID is what keeps a replacement from receiving the command.
checked_adb() {
    observed=$(identity) || refuse
    [ "$observed" = "$boot" ] || refuse
    target "$@"
}

mkdir -p "$out"
checked_adb root || refuse
# adbd restarts as root on a new connection: take its transport ID, with a
# bounded wait, and check it is the same emulator before using it.
remaining=30
until transport=$(listed); do
    [ "$remaining" -gt 0 ] || refuse
    remaining=$((remaining - 1))
    sleep 1
done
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
