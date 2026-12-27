# Expanded usage disclosure fixture (source-only slice)

This test-only fixture checks the expanded usage disclosure in the real `AgentScreen` with fake state and fake bridge responses. It is stacked on draft PR #322; it does not change product behavior or claim to be an approval pack.

## Source and validation

- Repository: `victorbonnet/enclos-app`.
- Base: draft PR #322 head `03aa378b5783243a798e1aecbf20b4c834cb31c3`, based on reference PR #259 head `35cbc2b70c91d60461e2622d8e0dd3b69b432304`.
- Test: `android/app/src/test/kotlin/io/github/victorbonnet/enclos/ExpandedUsageDisclosureFixtureTest.kt`.
- From `android/` on Linux, command: `source ~/org/tooling/env.sh && ./gradlew :app:testDebugUnitTest --tests io.github.victorbonnet.enclos.ExpandedUsageDisclosureFixtureTest --rerun-tasks`.
- Result: `BUILD SUCCESSFUL`; the named Robolectric test ran once, with 0 failures, 0 errors and 0 skipped. The XML result is `android/app/build/test-results/testDebugUnitTest/TEST-io.github.victorbonnet.enclos.ExpandedUsageDisclosureFixtureTest.xml`.
- The full Android suite, lint, `just ci`, emulator/device, screenshot and pixel checks were not run.

## Why Refresh was absent

`Shell.kt`'s `ScopedUsageSection` starts `model.loadScopedUsage(...)` from a `LaunchedEffect` when scoped usage is available. `AppModel.loadScopedUsage` replaces the scoped entry with `HostUsage.loading(...)`, which has a non-null request. `ScopedUsageSection` only shows Refresh when the section is available and `usage.request == null`. `FakeBridge.attach` records the outbound request but does not answer it. Therefore the production state correctly remained loading and Refresh was not in the semantics tree; scrolling could not reveal it. The fixture's former pre-seeded loaded state was overwritten before the test could observe it. The old fixture also used an agent key that did not match the screen's sandbox/agent lookup.

The corrected test leaves scoped state unseeded, observes requests matching the actual sandbox and agent, verifies the request window/bucket/cost, and answers each request through `model.receive` using that request's own id. This retains the real loading/loaded transition rather than forcing Refresh into view.

## Exercised states and limits

At 360 × 720 dp in the light theme, the fixture mounts production `AgentScreen` with a fake agent, one running task and fake usage data. It asserts that the Usage row's state description is Collapsed with its 24-hour summary shown, then Expanded with that summary gone after a click, and representative daily/scoped content. It verifies the 7-day default request, absence of Refresh while loading, loaded content and chart semantics, and that changing the chart measure to Tokens issues no usage request. It then clicks the 24-hour tab and checks the resulting request and selected state, then clicks Refresh and checks a new request for the same window. The answer to Refresh gives different fake totals: the previous scoped total stays until it arrives, then the new one replaces it in the total and in the chart's semantics. Three scoped requests are answered with matching ids. The host-wide recent request is intentionally unscoped and not counted.

This is Robolectric semantics evidence only. It does not establish rendered appearance, pixel fidelity, simultaneous viewport visibility, accessibility, large-text or other-size behavior, dark theme, iOS behavior, real bridge integration, or native functional parity. The fixture uses fake values and no screenshots or owner approval are included or implied. Existing design, exact-image and functional QA gates remain separate.
