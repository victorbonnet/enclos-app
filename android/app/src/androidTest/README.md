# Connected FakeBridge tests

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
