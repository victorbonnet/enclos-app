# Collapsed usage disclosure fixture (source-only slice)

This is a test-only fake-data fixture for the collapsed usage disclosure and nearby agent/task context. It mounts the actual `AgentScreen` from the reference PR; it is not a standalone UI mock or a complete approval pack.

## Exact source and build identity

- Repository: `victorbonnet/enclos-app`
- Reference PR #259 source: `35cbc2b70c91d60461e2622d8e0dd3b69b432304` (`codex/257-agent-usage`)
- Fixture source commit: `1dce171ef32be7495b3a4339741274685c6447b6`, directly after initial fixture commit `272cd7c615c395adf437b4187e20d68cdaa7a7cc`, both based on the PR #259 head.
- Fixture source: `android/app/src/test/kotlin/io/github/victorbonnet/enclos/CollapsedUsageDisclosureFixtureTest.kt`; the follow-up commit tightens displayed/state/request assertions and gives the fake task a recent start.
- Core prerequisite: `org-dev just core-android` passed on the unchanged PR #259 product source (before the test-only follow-up); no Rust source changed in either fixture commit.
- Test command, from `android/`: `source ~/org/tooling/env.sh && ./gradlew :app:testDebugUnitTest --tests io.github.victorbonnet.enclos.CollapsedUsageDisclosureFixtureTest --rerun-tasks`. Passed on Linux at fixture source commit `1dce171ef32be7495b3a4339741274685c6447b6` (24s; 32 actionable tasks executed). The full Android test suite, lint and `just ci` were not run.
- Renderer: Robolectric/Compose UI test. No APK, device, emulator, VM, screenshot, or pixel comparison was produced.

## What the fixture exercises

The single test supplies a fake agent, one running task and a fake usage report to `AgentScreen` under `EnclosTheme`. It uses the actual production `AgentTasks`, `AgentUsageSection`, `SettingRow`, and surrounding screen layout through `AgentScreen`; it copies or extracts none of those components and changes no production visibility or behavior. At 360 × 720 dp, in the light theme, it asserts that:

- the task's title is displayed once scrolled to;
- the `Usage` row is displayed once scrolled to, its state is `Collapsed`, and it shows the populated 24-hour summary, `851.9k tokens · 24h`;
- the `Usage · last 24 hours` heading is absent;
- the page sent one `usage.get`, for the whole host, and none that names a sandbox or an agent.

The host-wide request is expected: the fake report is seeded directly in the model and is old, so the page asks for the host's last 24 hours again and keeps showing the last answer meanwhile. The fake bridge never answers it.

## Limits and unmet work

This proves source-level composition and collapsed-state semantics only. Robolectric semantics assertions are not visual evidence: "displayed" means within the window's bounds after a scroll, not that the task and the `Usage` row are on screen together or that nothing covers them. They do not establish pixel fidelity, contrast, 48dp target size, TalkBack behavior, or anything on iOS, where this is not built. The fixture does not assert the order of the sections, and does not cover receiving a report from a bridge, opening the disclosure, large text, other screen sizes, the dark theme, or a row without a summary (loading, error, no usage). Its report has no cost, which the collapsed row does not show. It is not the full approval pack; no owner approval is requested or implied. Existing VM reset refusal and design/functional QA gates are unchanged. Any expanded-state design, visual capture, owner approval, implementation, and landing remain separate work and gates.
