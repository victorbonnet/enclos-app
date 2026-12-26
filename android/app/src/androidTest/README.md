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

# Host update offer captures

`HostUpdatePreviewDeviceTest` captures the four approved states of the host update
offer and reads their rows through Android's own accessibility nodes. It hosts the
screens in the debug build's empty `ComponentActivity` with synthetic text: no
bridge, pairing, navigation or loopback address is needed. Nothing in the app opens
these screens, so this is how to see them on a device.

Install the debug and test APKs on a disposable emulator, unlocked, in portrait, at
1080x2400, 420 dpi and font scale 1.0 (what the approved images used), then run the
class as below. The approved images also have a plain 24dp (63px) status bar, while the
emulator usually enables its AVD's phone overlays (`….emulation.pixel_6`, a 128px bar
that starts every page 65px lower). The run turns those overlays off and on again after
it, and a capture fails if the status bar is not 24dp, as on a phone with a taller one.

```sh
adb shell am instrument -w -e class io.github.victorbonnet.enclos.HostUpdatePreviewDeviceTest \
  io.github.victorbonnet.enclos.test/androidx.test.runner.AndroidJUnitRunner
adb pull /sdcard/Android/data/io.github.victorbonnet.enclos/files/host-update-preview/
```

| File | State |
| --- | --- |
| `1-update-available.png`, `.txt` | The update-available page, Release selected |
| `2-review-update-top.png`, `.txt` | The review page as it opens |
| `3-review-update-bottom.png`, `.txt` | The review page scrolled to its end |
| `4-confirmation.png`, `.txt` | The confirmation dialog over that page |
| `tree-selected-Release.txt`, `tree-selected-Dev.txt` | The review page's nodes with each track selected |

Each `.txt` is the active window's accessibility tree when the image was taken: for
the confirmation, the dialog's window only. The run fails unless each track row,
selected or not, is one radio node with its name and description, its state and a
labelled click action. It removes an earlier run's files first, so a missing file is a
state this run did not reach. Light theme only. The run checks neither what TalkBack
speaks nor anything about a real host or updater.
