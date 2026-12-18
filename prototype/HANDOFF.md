# Prototype status and handoff

## Scope
- Repository: `~/org/worktrees/enclos-app/t_930e3de3`, branch `org/t_930e3de3-agents-button`, PR 248 (draft).
- Base: `a9bb149e3a0d3d94a47fd49bc469de933c2425a5`. This file describes the prototype as changed on top of head `12c431d1433e69a430772a9a466e9b8485bd6622` to fix the independent review's dark-contrast and large-font findings.
- Prototype: `prototype/`, a standalone Android application (`io.github.victorbonnet.enclos.prototype`). It changes no production source, spec or design, and uses no bridge, live data, credentials, push or network.
- Roster, host, sandbox and task labels are fake. Nothing here is approved: owner approval is pending.

## What the prototype compiles
Only `prototype/app/src/main/java`. It does **not** compile anything from `android/app`; earlier versions of this file and `README.md` said it reused the app's `AgentsHeader`, `SideBySideOrStacked` and `Parts.kt`, which was wrong.

- `prototype/MainActivity.kt`: the mock screen. A title row with Light/Dark and Normal/Long text toggles, the header, and a fake roster (three agents, two of them working) that the Working only switch filters.
- `prototype/AgentsHeader.kt`: a local mock of the Agents header: `N agents`, the outlined `N working` pill (tapping it shows the one-line work explanation under the header), and the right-hand `Working only` label and switch as one toggleable control. It also holds a local copy of the app's `SideBySideOrStacked` layout (the app's is private to `Screens.kt`).
- `ui/Theme.kt`, `ui/Motion.kt`: copies of the app's files, byte-identical to `android/app` at the base above (`git diff --no-index` prints nothing).

How the mock differs from the app's own header: its count and pill share one line rather than a column; its pill has no info mark or chevron; the explanation shows only when the pill is tapped, never because Working only is on, so no explanatory line appears under the switch; and the switch is Material's `Switch` coloured with the palette rather than the app's `AppSwitch`.

## Fixes in this change
- **Dark theme.** `EnclosTheme` only provides colours; nothing drew `palette.bg`, so the dark palette's pale text sat on the window's light default background. The screen now draws `palette.bg` behind everything. The pill keeps its accent outline when open, as the app's does, instead of relying on its `surface` fill, which in dark is close to `bg`. The status and navigation bars' icons follow the theme shown (`enableEdgeToEdge` with `SystemBarStyle.auto`, as in the app's `MainActivity`).
- **Status bar.** The screen is drawn edge to edge and now pads itself by `WindowInsets.safeDrawing`, so the title row no longer runs under the status bar (it did in the earlier captures).
- **Large font.** The header row was a plain `Row` with two unweighted groups, so at large font scale the count pill, `Working only` and the switch collided and the switch reached the screen edge. The header and the title row now use `SideBySideOrStacked`, the app's measured layout: see below.

## Layout
`SideBySideOrStacked` measures both groups' full intrinsic widths. When they fit with a 16dp gap, they share one line, the switch group at its own width flush to the 16dp trailing inset: the compact normal-font presentation, unchanged. When they don't (for example font scale 1.5 on a narrow phone), the `Working only` row moves under the count and spans the line, its label at the start and the switch still at the 16dp trailing inset, as the app's header stacks. The label is weighted, so the switch is measured first and never squeezed; a long label wraps instead. The title row uses the same layout, its toggles kept at the end when they move under `Agents`.

These widths are reasoned from the code, not measured on a screen.

## Verification
- Build for this correction: **not run by this publication task**. The earlier implement harness reported `org-dev android/gradlew -p prototype --no-daemon :app:assembleDebug` as successful and gave a local APK digest, but that result was not independently verified; this task did not inspect or run that APK. No build was retried or rerouted. The reported APK is not committed, and no new APK was installed or captured.
- Not run with these fixes: install, launch, screenshots, emulator or device checks at any font scale or theme, TalkBack, contrast measurement. The dark background, bar icons, status-bar padding and large-font stacking are therefore unverified on a screen.

## Earlier captures and the APK they came from
The five screenshots kept outside the repository for this prototype (`light`, `dark`, `large-text`, `several-tasks`, `switch-on`) were taken before these fixes and do not show them; they are kept unchanged. Their own handoff records an emulator install of a locally built prototype APK and `android-emu screenshot` captures, but no installed-APK digest, raw transcript or emulator readback. Its last recorded successful build was at `3f2b5aa`; the APK installed was built after `12c431d`, which by itself does not tie it to a source revision. An independent rebuild at `12c431d` produced an APK whose packaged entries all match the retained local APK's, though the two files' bytes differ. That supports the retained local APK matching the `12c431d` source; it does not establish that this APK was the one installed, nor that the captures came from it. This change's build wrote over the worktree's local `app-debug.apk`; if that was the retained APK, it is no longer there.

## Commands
From the repository root, with the shared tooling:

```sh
"$HOME/org/tooling/org-dev-proxy" android/gradlew -p prototype --no-daemon :app:assembleDebug
adb install -r prototype/app/build/outputs/apk/debug/app-debug.apk
adb shell monkey -p io.github.victorbonnet.enclos.prototype 1
```

To check large text, set the font scale before launch (`adb shell settings put system font_scale 1.5`) and reset it afterwards (`adb shell settings put system font_scale 1.0`). Use the in-app Light/Dark, Normal/Long text and Working only controls. Record the installed APK's SHA-256 and where each screenshot was taken: an emulator or device capture, or a JVM render.

## Next
An independent review of these fixes, then new emulator captures in light and dark themes at font scale 1.0 and 1.5, with Working only off and on, then owner approval. Nothing is promoted to production.
