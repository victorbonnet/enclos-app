---
status: proposed
---

# Releases are signed with their own key, in a job that only signs

The one build installed on phones is a debug build: any computer the phone trusts for debugging can read a debuggable app's data and run code in it, and its signing key is readable by every CI run of a branch (ADR 0004).

Decision (proposed): **release builds are not debuggable and are signed with a key of their own, which only a separate CI job that builds nothing can read.** The `release` workflow runs on `main` only, after a push or by hand. One job builds an unsigned APK, with no signing secret. A second one, in a GitHub environment named `release`, holds the key, runs no Gradle, no dependency and no code of this repository, and signs that APK with the Android SDK's `apksigner`. Without the environment's secrets it says so and signs nothing. On a laptop, Gradle signs with the keystore named by `ENCLOS_RELEASE_KEYSTORE`; with none named, the APK stays unsigned. No path falls back to the debug key.

Reason: whoever holds the key can ship an update that runs as the app, with its device keys and conversations. A build runs many plugins and dependencies; signing needs none of them.

## Considered options

- **Sign inside the Gradle build in CI**, as debug builds do: one job, but every plugin and dependency could read the key.
- **Play App Signing**: Google keeps the key and can recover from a lost upload key, but it needs a Play listing. It can take over this key later.
- **Shrink with R8**: a smaller APK, but UniFFI's bindings call the core through JNA by reflection, and a missing keep rule fails only when the code runs. Off until keep rules have been tried on a phone.

## Consequences

- A release does not install over a debug build, nor the reverse: moving a phone from one to the other means uninstalling, which forgets its pairings.
- Losing the key means every phone uninstalls once. Its owner keeps an offline copy.
- The environment's own rule, deployment from `main` only, is what keeps a changed workflow on a branch from the key. It is a repository setting, not something this repository's files enforce.
- A release's version code is 1000 plus the workflow's run number. Renaming the workflow's file restarts that count, so it needs a higher base then.
- So that no code is built twice or after a higher one, the build refuses a rerun, and any run that is not the newest of a complete run history: a run overtaken by a newer one, or every run once a run has been deleted, until the check is changed.
