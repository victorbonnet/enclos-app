# Instrumented tests

`scripts/run-instrumented-tests.sh <output folder>` runs every class here on a
disposable, root-capable emulator, clearing the app's data before each, as many
classes refuse an app that holds any. The `instrumented` workflow does it each
night and by hand, not for each pull request. `ExternalFilePickerTest` skips
itself: it needs a driver outside the test.

## Connected FakeBridge tests

Run `ConnectedNeedsYouCaptureTest` on a clean disposable Android emulator with
a root-capable image. After boot, add the FakeBridge address to the emulator's
loopback interface before running the class or the full instrumented suite.

```sh
adb root
adb wait-for-device
adb shell ip addr replace 100.127.255.254/32 dev lo
```

The connected tests bind their listeners to this address. It falls inside the
production tailnet range and stays on the emulator. Dispose of the emulator
after the run, or remove the alias with
`adb shell ip addr del 100.127.255.254/32 dev lo`.
