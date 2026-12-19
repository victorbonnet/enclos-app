# Agents prototype handoff

## Scope

Source correction for task `t_f595334e` following review `t_d9a7e56e`, comment 10076. Draft enclos-app #248 uses branch `org/t_930e3de3-agents-button`, PR base `a9bb149e3a0d3d94a47fd49bc469de933c2425a5`. This correction starts from `c7956f9eb2d46b3f94cf52e11f465e1c5d4e4b58`. Owner visual approval remains pending.

The standalone application `io.github.victorbonnet.enclos.prototype` uses only its own sources under `prototype/app/src/main/java`. It changes no production code, spec, design or dependencies. All data and actions are local. There is no bridge, network, push or credential use.

## Source and interaction

- `MainActivity.kt` keeps the theme and fixture controls above the list. The header is the first keyed item of the scrolling list, including in the no-host case. The paired fixtures use one connected host and one sandbox. Counts, row activity and filtering use the same fake busy flags independently of task records. The counts cover the full roster even when filtered or folded.
- `AgentsHeader.kt` keeps the proposed total over quiet, static `Type.meta` working text. There is no count button or explanatory line in either switch state. The label and palette-coloured Material switch share one toggleable row. The local copy of `SideBySideOrStacked` measures both groups with a 16 dp gap and stacks the control at full width when needed. The switch remains right-aligned inside 16 dp horizontal padding. With no host the header omits the switch.
- `RosterParts.kt` adapts the app’s `Screens.kt`, `AgentListRow.kt` and `ui/Parts.kt` locally. The app’s helpers include private functions and depend on app models, photo infrastructure and glyphs outside this standalone module. The local components take fake values and callbacks. They reproduce the host fold and connection mark, host details link, sandbox mark and note, gradient initials, working ring and wave, status, chevrons, 48 dp task disclosure and indented task branches. The mock draws its own chevron and omits photos, usage, attention badges and management actions. Destination taps show a local dialog.
- `ui/Theme.kt` and `ui/Motion.kt` remain local copies. The screen draws the palette background, applies safe drawing insets and requests system bar styles for the selected theme.

See [the fixture table](README.md#fixtures) for Paired, Long text, No host, Zero working and No match. Tasks start collapsed. The host stays open while filtering. Show all agents clears only Working only and requests switch focus. No match simulates a fixed empty search result without a search field. Pair a host opens a placeholder.

## Verification limits

No build, tests, install, launch, render, capture, VM, device, contrast, TalkBack or focus checks were run for this correction. Layout, motion and semantics describe source intent only. The earlier dark-background, system-bar and large-font correction on top of `12c431d1433e69a430772a9a466e9b8485bd6622` also lacked screen verification.

An earlier implementation harness reported success for `org-dev android/gradlew -p prototype --no-daemon :app:assembleDebug` and supplied a local APK digest. That result was never independently verified. The publication task ran no build and did not inspect or run that APK. No APK is committed. A separate proxy build refusal was incompletely recorded. Its exact operation and enforcing layer remain unconfirmed. This correction did not retry or reroute it. Android app CI does not establish a standalone prototype build.

## Earlier captures and the APK they came from
The five screenshots kept outside the repository for this prototype (`light`, `dark`, `large-text`, `several-tasks`, `switch-on`) were taken before these fixes and do not show them; they are kept unchanged. Their own handoff records an emulator install of a locally built prototype APK and `android-emu screenshot` captures, but no installed-APK digest, raw transcript or emulator readback. Its last recorded successful build was at `3f2b5aa`; the APK installed was built after `12c431d`, which by itself does not tie it to a source revision. An independent rebuild at `12c431d` produced an APK whose packaged entries all match the retained local APK's, though the two files' bytes differ. That supports the retained local APK matching the `12c431d` source; it does not establish that this APK was the one installed, nor that the captures came from it. The earlier handoff reports that a prior build overwrote the worktree's local `app-debug.apk`; if that was the retained APK, it is no longer there.

## Remaining review

Independent review of the revised head and resolution of the proxy refusal by the Director remain outstanding. Any future authorized verification should tie the installed APK digest and captures to that revision, cover light and dark themes, narrow widths, normal and large text, both switch states, task expansion and the empty fixtures, and check contrast, focus and TalkBack. Current-source captures and owner approval remain outstanding.
