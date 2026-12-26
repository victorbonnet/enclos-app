#!/bin/sh
# A two-class fixture and a fake adb. No SDK, APK or device required.
set -eu
cd "$(dirname "$0")/.."
tmp=$(mktemp -d "$PWD/.instrumented-test.XXXXXX")
cleanup() {
    status=$?
    if [ "$status" -eq 0 ]; then
        rm -rf "$tmp"
    else
        printf 'fixture evidence retained: %s (scenario=%s, exit=%s)\n' "$tmp" "${scenario:-setup}" "$status" >&2
    fi
}
trap cleanup EXIT
mkdir -p "$tmp/scripts" "$tmp/android/app/src/androidTest/kotlin"
cp scripts/run-instrumented-tests.sh "$tmp/scripts/"
echo '@Test' > "$tmp/android/app/src/androidTest/kotlin/Example.kt"
echo '@Test' > "$tmp/android/app/src/androidTest/kotlin/Second.kt"
cd "$tmp"
export PATH="$tmp:$PATH"
printf '#!/bin/sh\nexit 0\n' > sleep
cat > adb <<'ADB'
#!/bin/sh
set -eu
echo "$*" >> calls
# preroot: after the last identity read, another emulator takes the serial
# just as root is sent. The checked connection is gone; the serial reaches the
# replacement, on a transport of its own.
if [ "$scenario" = preroot ] && [ "${3:-}" = root ]; then touch swapped; fi
if [ -f swapped ]; then
    if [ "$*" = 'devices -l' ]; then
        echo 'List of devices attached'
        echo 'emulator-5554 device product:sdk model:sdk transport_id:2'
        exit 0
    fi
    case "${1:-} ${2:-}" in
        '-s emulator-5554'|'-t 2') ;;
        *) exit 1 ;;
    esac
    shift 2
    echo "$*" >> replacement
    case "$*" in
        get-state) echo device ;;
        get-serialno) echo emulator-5554 ;;
        'shell getprop '*) echo 1 ;;
        'shell cat /proc/sys/kernel/random/boot_id') echo other ;;
    esac
    exit 0
fi
if [ "$*" = get-serialno ]; then
    [ "$scenario" != noserial ] || exit 1
    if [ "$scenario" = phone ] || [ -f rooted ]; then echo phone; else echo emulator-5554; fi
    exit 0
fi
# adbd's restart as root is a new connection, so a new transport ID: 1 before
# root, 3 after it.
if [ -f rooted ]; then id=3; else id=1; fi
if [ "$*" = 'devices -l' ]; then
    echo 'List of devices attached'
    # dup, noid and offline: the listing after root; the _pre ones: before it.
    case "$scenario" in
        dup|noid|offline) if [ -f rooted ]; then listing=$scenario; else listing=; fi ;;
        *_pre) listing=${scenario%_pre} ;;
        *) listing= ;;
    esac
    case "$listing" in
        dup)
            echo "emulator-5554 device product:sdk model:sdk transport_id:$id"
            echo "emulator-5554 device product:sdk model:sdk transport_id:$((id + 1))" ;;
        noid) echo 'emulator-5554 device product:sdk model:sdk' ;;
        offline) echo "emulator-5554 offline transport_id:$id" ;;
        *) echo "emulator-5554 device product:sdk model:sdk transport_id:$id" ;;
    esac
    touch pinned
    exit 0
fi
case "$1 $2" in
    # replaced: an identical emulator now answers on the serial, so a fallback
    # from the transport to the serial would go through.
    '-s emulator-5554') [ "$scenario" = replaced ] || exit 2 ;;
    "-t $id")
        [ -f pinned ] || exit 2
        if [ "$scenario" = replaced ] && [ -f installed ]; then exit 1; fi ;;
    *) exit 2 ;;
esac
shift 2
if [ -f rooted ] && [ "$scenario" = loss ]; then exit 1; fi
case "$*" in
    get-state) echo device ;;
    get-serialno)
        if [ -f rooted ] && [ "$scenario" = switch ]; then echo phone; else echo emulator-5554; fi ;;
    'shell getprop ro.kernel.qemu')
        case "$scenario" in
            bootprop|physical) echo 0 ;;
            late) [ -f cleared ] && echo 0 || echo 1 ;;
            late_install) [ -f installed ] && echo 0 || echo 1 ;;
            changed) [ -f rooted ] && echo 0 || echo 1 ;;
            *) echo 1 ;;
        esac ;;
    'shell getprop ro.boot.qemu')
        case "$scenario" in
            physical|late|late_install|changed) echo 0 ;;
            *) echo 1 ;;
        esac ;;
    'shell cat /proc/sys/kernel/random/boot_id')
        if [ -f flipped ] || { [ -f rooted ] && [ "$scenario" = reused ]; }; then echo second; else echo first; fi ;;
    root) touch rooted ;;
    'shell ip '*|logcat*) ;;
    install*) touch installed ;;
    'shell pm clear '*) touch cleared; echo clear >> clears ;;
    'shell am instrument '* )
        if [ "$scenario" = testfail ]; then echo 'INSTRUMENTATION_FAILED'; exit 1; fi
        echo 'OK (1 test)' ;;
    *) exit 2 ;;
esac
# Another emulator takes the port right after one given command.
case "$scenario:$*" in
    'late_ip:shell ip '*) touch flipped ;;
    'late_install2:install '*) [ "$(grep -c ' install ' calls)" -lt 2 ] || touch flipped ;;
    'late_am:shell am instrument '*) [ "$(grep -c ' shell am instrument ' calls)" -lt 2 ] || touch flipped ;;
esac
ADB
chmod +x adb sleep
export scenario

n() { grep -c -- "$1" calls || true; }

for scenario in phone physical noserial switch loss changed reused dup noid offline \
    dup_pre noid_pre offline_pre late_ip late_install replaced late_install2 late late_am bootprop success testfail preroot; do
    rm -f rooted cleared installed clears pinned flipped swapped replacement
    : > calls
    code=0
    sh scripts/run-instrumented-tests.sh out >run.out 2>&1 || code=$?
    # The commands that reached the device: install, ip, pm clear, am instrument, logcat
    done_ops="$(n ' install ') $(n ' shell ip ') $(n ' shell pm clear ') $(n ' shell am instrument ') $(n ' logcat')"
    case "$scenario" in
        success|bootprop) want="0 2 1 2 2 1" ;;
        testfail) want="1 2 1 2 2 1" ;;
        phone|physical|noserial|switch|loss|changed|reused|dup|noid|offline|*_pre|preroot) want="1 0 0 0 0 0" ;;
        late_ip) want="1 0 1 0 0 0" ;;
        late_install|replaced) want="1 1 1 0 0 0" ;;
        late_install2) want="1 2 1 0 0 0" ;;
        late) want="1 2 1 1 0 0" ;;
        late_am) want="1 2 1 2 2 0" ;;
        *) exit 1 ;;
    esac
    [ "$code $done_ops" = "$want" ]
    case "$scenario" in
        phone|physical|noserial) [ ! -f rooted ] ;;
        success|bootprop) [ "$(wc -l < clears | tr -d ' ')" = 2 ] ;;
        testfail) grep -q '^run-instrumented-tests: failed:' run.out ;;
        *_pre)
            [ ! -f rooted ]
            grep -q '^run-instrumented-tests: cannot verify the same emulator' run.out ;;
        preroot)
            # Nothing reached the replacement: no root, no device change.
            [ -f swapped ]
            [ ! -f rooted ]
            if [ -f replacement ] && grep -qE '^(root|install|shell ip |shell pm clear |shell am instrument |logcat)' replacement; then exit 1; fi
            grep -q '^run-instrumented-tests: cannot verify the same emulator' run.out ;;
        *)
            [ -f rooted ]
            grep -Eq '^run-instrumented-tests: (cannot verify the same emulator|this is not an emulator)' run.out ;;
    esac
    [ "$(head -1 calls)" = get-serialno ]
    # Every later command goes to a listed transport ID, never to the serial.
    if tail -n +2 calls | grep -qvE '^(-t [13] |devices -l$)'; then exit 1; fi
    if sed -n '1,/^devices -l$/p' calls | grep -q '^-t '; then exit 1; fi
    # Root goes once, to the checked connection; after it, only the connection
    # adbd came back on.
    if grep -q ' root$' calls; then
        [ "$(grep -c ' root$' calls)" = 1 ]
        grep -qx -- '-t 1 root' calls
        if sed -n '1,/ root$/p' calls | grep -q '^-t 3 '; then exit 1; fi
        if sed -n '/ root$/,$p' calls | sed 1d | grep -q '^-t 1 '; then exit 1; fi
    fi
done
echo "Emulator binding checks passed"
