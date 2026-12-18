# Prototype status and handoff

## Scope and provenance
- Repository: `~/org/worktrees/enclos-app/t_930e3de3`
- Branch: `org/t_930e3de3-agents-button`
- Base: `a9bb149e3a0d3d94a47fd49bc469de933c2425a5` (the requested `origin/main` base)
- Prototype: `prototype/` (isolated Android application module)
- Source reused by the prototype: `android/app/src/main/kotlin/io/github/victorbonnet/enclos/Screens.kt` (`AgentsHeader` and `SideBySideOrStacked`), `ui/Theme.kt`, and `ui/Parts.kt`.
- Roster and task labels are fake. Prototype changes no production sources and uses no bridge, live data, credentials, push or network behavior.

## Design correction
The trailing control is part of the production header's right-hand group. `SideBySideOrStacked` measures both groups: with adequate width it places the second group flush to the header's right inset; if the full intrinsic widths do not fit, it stacks rather than squeezing the button into an awkward position. The prototype exposes normal/long-name and light/dark toggles and uses the actual shared `AgentsHeader`, including a working-count action and Working only switch. This is the intended corrected behavior to inspect; Victor has not approved it.

## Verification
- Worktree creation succeeded with `org-worktree new enclos-app t_930e3de3 agents-button a9bb149e3a0d3d94a47fd49bc469de933c2425a5`; HEAD was verified at the exact requested base.
- Device check: `adb devices -l` returned only `List of devices attached`, no device.
- Emulator check: `emulator -list-avds` returned `/usr/bin/bash: emulator: command not found`. `emulator` is not installed/on PATH; no AVD is listed.
- Build attempted: `org-dev ../android/gradlew --no-daemon :app:assembleDebug` from `prototype/`; failed during dependency resolution because Google Maven is unreachable: `dl.google.com: Temporary failure in name resolution`. No APK produced, no install/launch possible, and no emulator screenshot captured. The earlier failed gradle-wrapper invocation from the module root (`./gradlew` not found) was corrected; this is not a successful build.
- No emulator inspection of normal/long text, dark theme, or accessibility has occurred. The existing Compose layout logic is shared verbatim through the source set; visual proof awaits an authorized emulator and successful dependency resolution.

## Commands when tooling/network are available
From repository root:

```sh
. "$HOME/org/tooling/env.sh"
cd prototype
../android/gradlew --no-daemon :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell monkey -p io.github.victorbonnet.enclos.prototype 1
```

Then use the in-app Light/Dark and Normal/Long text buttons and capture screenshots with the authorized emulator. Do not describe JVM images as emulator captures.

## Next
Independent review is requested for this prototype/source and handoff. Emulator execution remains an explicit unmet acceptance item; owner approval remains pending. No production implementation is promoted.
