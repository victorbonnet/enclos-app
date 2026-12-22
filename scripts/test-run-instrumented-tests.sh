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
if [ "$*" = get-serialno ]; then
    [ "$scenario" != noserial ] || exit 1
    if [ "$scenario" = phone ] || [ -f rooted ]; then echo phone; else echo emulator-5554; fi
    exit 0
fi
if [ "$*" = 'devices -l' ]; then
    echo 'List of devices attached'
    case "$scenario" in
        dup)
            echo 'emulator-5554 device product:sdk model:sdk transport_id:1'
            echo 'emulator-5554 device product:sdk model:sdk transport_id:2' ;;
        noid) echo 'emulator-5554 device product:sdk model:sdk' ;;
        offline) echo 'emulator-5554 offline transport_id:1' ;;
        *) echo 'emulator-5554 device product:sdk model:sdk transport_id:1' ;;
    esac
    touch pinned
    exit 0
fi
case "$1 $2" in
    # replaced: an identical emulator now answers on the serial, so a fallback
    # from the pinned transport to the serial would go through.
    '-s emulator-5554') [ ! -f pinned ] || [ "$scenario" = replaced ] || exit 2 ;;
    '-t 1')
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
    late_ip late_install replaced late_install2 late late_am bootprop success testfail; do
    rm -f rooted cleared installed clears pinned flipped
    : > calls
    code=0
    sh scripts/run-instrumented-tests.sh out >run.out 2>&1 || code=$?
    # The commands that reached the device: install, ip, pm clear, am instrument, logcat
    done_ops="$(n ' install ') $(n ' shell ip ') $(n ' shell pm clear ') $(n ' shell am instrument ') $(n ' logcat')"
    case "$scenario" in
        success|bootprop) want="0 2 1 2 2 1" ;;
        testfail) want="1 2 1 2 2 1" ;;
        phone|physical|noserial|switch|loss|changed|reused|dup|noid|offline) want="1 0 0 0 0 0" ;;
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
        *)
            [ -f rooted ]
            grep -Eq '^run-instrumented-tests: (cannot verify the same emulator|this is not an emulator)' run.out ;;
    esac
    [ "$(head -1 calls)" = get-serialno ]
    if tail -n +2 calls | grep -qvE '^(-s emulator-5554 |-t 1 |devices -l$)'; then exit 1; fi
    # The serial before the transport is listed, the transport only after it.
    if sed -n '1,/^devices -l$/p' calls | grep -q '^-t '; then exit 1; fi
    if sed -n '/^devices -l$/,$p' calls | grep -q '^-s '; then exit 1; fi
done
echo "Emulator binding checks passed"
