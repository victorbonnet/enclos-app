# Usage disclosure prototype handoff

- **Repository:** `victorbonnet/enclos-app`
- **Base:** `origin/main` at `66dfaedfb1dceadead7e8b0efce5d48ce50184f4` (verified after fetch).
- **Reference:** PR #259 head verified as `35cbc2b70c91d60461e2622d8e0dd3b69b432304`. The prototype does not modify or include that PR branch.
- **Branch / source revision:** `org/t_e633bfb1-usage-disclosure-prototype` / `ac90d80eacf86c802325ecdcfa967f3c6fda4b90`.
- **Files:** debug-only exported `UsageDisclosurePrototypeActivity` in `android/app/src/debug/kotlin/io/github/victorbonnet/enclos/UsageDisclosurePrototypeActivity.kt`; debug manifest registration.
- **Fake-data content:** three existing-task examples (running, blocked, done); a collapsed Usage card and an interactive expanded disclosure with the last-24-hours summary and cost/tokens text. Uses the real `EnclosTheme`; no bridge or personal data.
- **Small screen / large text plan:** content is a vertically scrollable Compose column with wrapped text and a 48dp disclosure control. Capture the initial collapsed and expanded states on a small phone, then expanded at 1.3x font scale and on a larger phone. These are capture instructions only; no viewport/font-scale render was run here.
- **Build prerequisite:** from worktree root, `source ~/org/tooling/env.sh && org-dev just core-android` — passed; generated both Android ABI libraries and Kotlin bindings.
- **Build command:** from `android/`, `source ~/org/tooling/env.sh && ./gradlew :app:assembleDebug` — **BUILD SUCCESSFUL**, 38 actionable tasks (8 executed, 30 up-to-date). The first compile attempt failed on unavailable Material icon imports; that source issue was fixed before the successful build.
- **APK:** `android/app/build/outputs/apk/debug/app-debug.apk` (built locally; SHA-256 `98e352987837b00b6b183bde06e332d86de2720da295ea99400e6eb805193b04`). Explicit debug component: `io.github.victorbonnet.enclos/.UsageDisclosurePrototypeActivity`.
- **Not done / omissions:** no VM/emulator, install, launch, capture, visual read-back, independent critique, or owner approval. The page is a debug-only stand-alone Compose mock with representative task cards; it does not instantiate the production `AgentScreen` or exercise app-model behavior. It is not evidence of visual or functional pass.
- **Next:** t_4e89ca33 may use this branch/source as the launchable fixture for its already-authorized capture route; continue its independent review and owner-approval gates. Do not treat this build as closing those gates.
