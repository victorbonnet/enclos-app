# Agents button prototype

Isolated Android application at `prototype/`. It compiles only its own sources: a local mock `AgentsHeader` (with a copy of the app's `SideBySideOrStacked` layout), a mock screen with a small fake roster, and copies of the app's `Theme.kt` and `Motion.kt`. It does not compile the app's sources. `Working only` and explanation controls are interactive; Light/Dark and Normal/Long text buttons make visual states easy to inspect. No bridge, network, credentials, push or live data.

## Build and install

From the repository root, with the shared tooling:

```sh
"$HOME/org/tooling/org-dev-proxy" android/gradlew -p prototype --no-daemon :app:assembleDebug
adb install -r prototype/app/build/outputs/apk/debug/app-debug.apk
adb shell monkey -p io.github.victorbonnet.enclos.prototype 1
```

The screen draws the theme's own background in light and dark and stays clear of the status bar. When the count and the `Working only` switch fit on one line, the switch sits at the 16dp trailing inset; when they don't (large font scale), the `Working only` row moves under the count, the switch still at the same inset. No explanatory line shows under the switch unless the working count is tapped. The prototype changes no production source.

None of this has been checked on a screen since these changes. The earlier implement harness reported a build success, but that result was not independently verified; this publication task ran no build. Earlier screenshots predate these changes, and which APK they were taken from is not established. Build status, provenance and what remains unchecked: `HANDOFF.md`.
