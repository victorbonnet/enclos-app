# Agents button prototype

Isolated Android application at `prototype/`. It compiles the existing production `AgentsHeader`, `SideBySideOrStacked`, `WorkingCount`, `Theme.kt` and `Parts.kt` from this repository, with a small fake roster. `Working only` and explanation controls are interactive; Light/Dark and Normal/Long text buttons make visual states easy to inspect. No bridge, network, credentials, push or live data.

## Build and install

From repository root, with the shared activation loaded:

```sh
. "$HOME/org/tooling/env.sh"
cd prototype
../android/gradlew --no-daemon :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell monkey -p io.github.victorbonnet.enclos.prototype 1
```

This task runner currently has neither an installed emulator binary/AVD nor a connected device, so install and screenshot commands were not run. `adb devices -l` returned only its header; `emulator -list-avds` returned command not found. The APK can be built if dependencies/tooling permit, but emulator evidence remains pending.

The corrected right alignment is the production `AgentsHeader`'s measured `SideBySideOrStacked`: when both groups fit, the switch group is placed at the right edge of the 16dp inset; when they do not, it stacks full-width rather than being squeezed or floating awkwardly. This prototype does not alter production source.

Theme and actual device font scale/resizing have not yet been validated in an emulator. Long-name roster text is configurable within the app.
