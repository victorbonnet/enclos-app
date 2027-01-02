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

# Runtime update confirmation save error

`RuntimeUpdateErrorAccessibilityDeviceTest.kt` mounts the production
`RuntimeUpdateSection` and its `ConfirmUpdate` dialog in the debug-only host
(`../debug/AndroidManifest.xml:29`). At base `66dfaedfb1dc`, see
`../main/kotlin/io/github/victorbonnet/enclos/RuntimeUpdateScreens.kt:51,161–191`
and `RuntimeUpdate.kt:37,170–178` in the same package. Once the dialog is open,
the test copies the fixture's `RuntimeUpdate.Confirm` with a synthetic error,
as in `../test/kotlin/io/github/victorbonnet/enclos/RuntimeUpdateSectionTest.kt:74,116`.
The callbacks do nothing. This exercises fixture composition only. It bypasses
navigation, AppModel, receipt storage and bridge routing. No save, update,
network connection, pairing, loopback alias or persistent app data is needed.

## Later authorized observation

Obtain independent review and separate runner authorization first. Use a clean,
unlocked disposable emulator, API 34+ for window-only screenshots, with no other
apps or overlays in front. Follow the runner's lease and reset procedure. Build
matching debug and instrumentation APKs with push disabled and scan both before
any authorized transfer. Use portrait, about 412 × 915 dp, and record actual
geometry, Android version and font scale. The device geometry can differ from
Robolectric's short window. Use a fresh run directory when exporting evidence.

For a service observation, start a timestamped poll before instrumentation and keep
it running through the short control. Use the emulator's clock for the poll timestamps;
`events.txt` records both epoch milliseconds and uptime for fixture markers, and event
records identify their uptime clock. From a second shell, poll the two settings and
`dumpsys accessibility` at a modest interval; retain only timestamps, enabled state,
the intended component entry, and whether that same service is enabled and bound.
If the polling tool cannot establish binding for the relevant interval, report the
service observation as inconclusive. Do not retain a full service dump.

```sh
adb shell settings --user current get secure accessibility_enabled
adb shell settings --user current get secure enabled_accessibility_services
adb shell dumpsys accessibility
```

Require `1`, the intended component in the enabled setting, and that same
service enabled and bound in the current user's dump. When the dump labels a
bound service rather than showing its component, match that label against the
enabled component's package and state any ambiguity. Installation or an enabled
entry alone cannot establish binding. The driver requests
`FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES` and never activates a service.
Service activation requires separate authorization.

Run each method separately with the emulator already configured at its required
system font scale. The test is filtered out by AndroidX `@SdkSuppress(minSdkVersion = 34)` on API below 34, before its methods run; therefore its per-test cleanup does not run on those devices. Do not export old files as evidence of a skipped run: use a clean emulator or remove the run directory before starting. A mismatched font scale is an assumption skip after the method has cleared its own output files. Check instrumentation's individual `INSTRUMENTATION_STATUS_CODE` values: require exactly one `0` for the method. The ordinary started status is `1`, and failures use a negative code; `-4` is an assumption skip. `OK (1 test)` alone is not sufficient. Android events may be delayed, coalesced or absent, including when no accessibility service is observing the window.

```sh
# At font scale 2.0
adb shell am instrument -r -w -e class io.github.victorbonnet.enclos.RuntimeUpdateErrorAccessibilityDeviceTest#longPreviewAtLargeText \
  io.github.victorbonnet.enclos.test/androidx.test.runner.AndroidJUnitRunner
# At font scale 1.0
adb shell am instrument -r -w -e class io.github.victorbonnet.enclos.RuntimeUpdateErrorAccessibilityDeviceTest#shortPreviewAtNormalText \
  io.github.victorbonnet.enclos.test/androidx.test.runner.AndroidJUnitRunner
adb pull /sdcard/Android/data/io.github.victorbonnet.enclos/files/runtime-update-error-accessibility/
```

Each method clears only its own `long/` or `short/` output folder. Before
exporting both folders, verify both methods ran successfully in this session or
start from a clean disposable emulator; otherwise a folder can contain older data.

In `long/` and `short/`, compare `before` and `arrival` PNGs with the accompanying
active-window node files. The long case also captures `scrolled` after forward
accessibility scrolls. Its error can be wholly clipped and therefore absent from
`arrival.txt`; `host composed error state` proves only the host state update, and the
visible error after scroll proves it arrived in the dialog. The short case requires
immediate visibility without scrolling. Both check the same dialog window and enabled
Update and Cancel controls. Node files include bounds, allowlisted labels, input and
accessibility focus and live-region values. Screenshots cover only the focused dialog.

`events.txt` includes paired epoch-millisecond and uptime markers for injection and
host composition, plus Android event uptime, type and change mask filtered by package
and dialog window ID. The listener excludes event text. Event presence does not prove
dialog delivery; the final visible-error assertion does. Events may be delayed,
coalesced or absent. Neither events nor focus snapshots establish what TalkBack spoke.
Export only fixture evidence before resetting and releasing the runner.
