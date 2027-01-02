# enclos-app

The mobile app for [enclos](https://github.com/victorbonnet/enclos): talk to the agents in your enclos sandboxes from your phone, over Tailscale. Android first, then iOS.

Status: a proposal being built, Android only. The app pairs with a host's bridge (`enclos app pair`), lists its agents and talks to them; push notifications are built and on only in a build given Firebase's settings (see Build); iOS is not built. What it does is in [`docs/spec.md`](docs/spec.md), its decisions in [`docs/adr/`](docs/adr/), the plan in [victorbonnet/enclos#145](https://github.com/victorbonnet/enclos/issues/145). Nothing in it is a security guarantee yet.

Agents can send [static HTML artefacts](docs/spec.md#5-messages): a self-contained page opens directly in the app, with Back and Share. Pages use inline CSS and embedded images or fonts; scripts, external resources and automatic navigation are unavailable. Tapping a web link shows its host and address, then opens it in the browser's Custom Tab where supported; the private page stays in its viewer. The channel tells the agent to write a UTF-8 `.html` file and send `MEDIA:/absolute/path/page.html`. HTML in a conversation's text still shows literally.

[Attachments open in the app](docs/spec.md#5-messages) when tapped, with Share available from the viewer. Images the phone decodes keep their full-screen viewer, and any other image opens as a document; PDFs have native scrolling and zoom, and UTF-8 text files up to 1 MiB show as selectable text. Unsupported documents, password-protected PDFs and failed PDF or text previews show a notice with **Share**, and **Open in another app** for a listed document type whose name has a matching extension: HTML, XHTML, SVG, XML, APKs and the like are offered to Share only. Handing a file to another app is always an explicit action, through the system's chooser.

Conversations can be [archived and restored](docs/spec.md#archived-conversations) across paired devices. Archived conversations stay searchable with their history intact; new activity leaves them archived. The bridge owns the flag, so Hermes and OpenClaw agents use the same behaviour without a runtime-specific archive command.

Supporting agents expose [Routines](docs/spec.md#routines): scheduled instructions, delivery choices and advanced runtime settings, with edit, pause/resume, run and delete controls. The runtime keeps and executes them while the phone is closed. Routines use an optional generic channel contract: a Hermes agent's routines can be created, edited, paused, deleted and, where the agent announces it, run; an OpenClaw agent's are listed and read only.

Agents can have [shared display names](docs/spec.md#agent-display-names), saved by the host and synchronized across phones. `comptoir-dev` can appear as **Gégé Commit** while keeping its address and `@handle`. Renaming needs a supporting host; updating only the phone does not enable it.

Supporting agents ask [questions with native choices](docs/spec.md#questions): single or multiple selection, Other, free text and Skip inside the conversation. Submitting answers the exact waiting question. Hermes uses its existing `clarify` tool, guided by a bundled channel skill. This needs an updated bridge and channel; ordinary numbered messages remain text.

[Runtime approvals](docs/spec.md#runtime-approvals) have native scope buttons too: review the complete command and reason, then Allow once, Allow for session, Always allow or Deny when offered. The exact native request stays with the runtime; approving it changes no enclos sandbox policy. The buttons need an updated Hermes, bridge and channel. With an older one, an approval arrives as text that shows the whole command and says the app cannot decide it. Typed approval commands are refused from everyone, whatever the Hermes: the bridge and its channel refuse them. Android is implemented; the spec and ADR define matching iOS behaviour.

Supporting agents report [what they use](docs/spec.md#a-hosts-page): each answer shows its model calls and tokens (`3 calls · 33.8k in (94% cached) · 96 out`), a conversation's actions show its whole usage, and a host's page shows what each agent used in your conversations over the last 24 hours, 7 days or 30 days. Hermes is the first runtime to report it; the counts are the runtime's own, a guide rather than a bill.

With an updated bridge, the host's person can create a sandbox and install a runtime from Agents on a paired phone. Runtime login and app channel setup continue on the host; restart the bridge after setup to list the agent.

## Build

Needs Rust (the version in `rust-toolchain.toml` is installed by `rustup`), the Android SDK, the NDK version named in `android/gradle/libs.versions.toml` (`sdkmanager "ndk;<version>"`), JDK 21 and [`cargo-ndk`](https://github.com/bbqsrc/cargo-ndk).

```sh
just android
```

It builds the Rust core for `arm64-v8a` and `x86_64`, generates its Kotlin bindings, and builds the debug app in `android/app/build/outputs/apk/debug/`. Each pull request's CI also uploads that debug build as an artifact (`enclos-debug-apk`). Only debug builds exist so far, and they are debuggable: with USB debugging on, `adb shell run-as` reads the app's private storage, so what [the spec](docs/spec.md#8-on-the-phone) says about data at rest holds for a release build, which is not configured yet.

`just screenshots` draws the app's screens to PNGs on the JVM, with no phone or emulator, for design ([how](docs/design-screens.md)); it needs the same tools and writes to `android/app/build/screenshots/`.

The Android dependencies are locked: `android/app/gradle.lockfile` names the version of each dependency of the app's configurations, direct and transitive, the lint and Kotlin compiler tools included, and a build that would resolve another version of one fails. After changing a dependency or a plugin, write the file again with `./gradlew :app:dependencies --write-locks` (from `android/`). Dependabot is meant to do it in its own pull requests; that is not yet seen in this repository, and a pull request of its that fails the `android` job needs the file written by hand. Not locked: the build script's own classpath. The artifacts' checksums are not verified.

Debug builds are signed with the project's one debug key, so any build installs over any other ([ADR 0004](docs/adr/0004-one-debug-signing-key-kept-out-of-git.md)). The key is not in git: put the keystore at `~/.android/enclos-debug.keystore` (or point `ENCLOS_DEBUG_KEYSTORE` at it); CI reads it from the `ENCLOS_DEBUG_KEYSTORE_B64` secret. A new machine gets it copied from one that has it, over a private channel (never the repository, an issue or a chat); `*.keystore` and `*.jks` are ignored by git. Without it, a build is signed with the machine's own debug key and installs only after uninstalling the app, which forgets its pairings.

The debug build is the one installed on phones for now, so no activity but `MainActivity` can be started by another app (the activities that Compose tooling and the Compose test manifest add are removed or kept for the app alone, and a test holds the merged manifest to that). Services, receivers and providers were not audited the same way. It is still a debuggable build.

Release builds are not debuggable and have a signing key of their own ([ADR 0022](docs/adr/0022-releases-are-signed-with-their-own-key-in-a-job-that-only-signs.md), proposed). The `release` workflow builds one on each push to `main`, or by hand, and signs it in a GitHub environment named `release`; without that environment's secrets it stays unsigned. So that no version code is built twice or after a higher one, it refuses a rerun and a run that a newer one has overtaken (dispatch a new run on `main` instead), and refuses every run once one of its runs has been deleted, until the check is changed. To set it up, make the key once, on a trusted machine, and keep an offline copy of the file and its password:

```sh
keytool -genkeypair -storetype PKCS12 -keystore enclos-release.keystore -alias enclos-release -keyalg RSA -keysize 4096 -validity 10000 -dname "CN=Enclos"
```

Then create the environment `release`, allow deployments from `main` only, and give it two secrets: `ENCLOS_RELEASE_KEYSTORE_B64` (the file in base64) and `ENCLOS_RELEASE_KEYSTORE_PASSWORD`. Do not make them repository secrets, which every branch's CI run can read. To sign on a laptop, point `ENCLOS_RELEASE_KEYSTORE` at the file, set `ENCLOS_RELEASE_KEYSTORE_PASSWORD`, and run `./gradlew :app:assembleRelease` from `android/`. A release does not install over a debug build.

Push notifications need Firebase's settings for the project the hosts send with ([ADR 0010](docs/adr/0010-firebase-settings-come-from-outside-git-and-push-is-off-without-them.md)), in `~/.android/enclos-firebase.properties` (or a file `ENCLOS_FIREBASE_PROPERTIES` names); CI reads it from the `ENCLOS_FIREBASE_PROPERTIES_B64` secret. Take the values from the Firebase console, Project settings, the Android app `io.github.victorbonnet.enclos`:

```properties
applicationId=1:000000000000:android:0000000000000000
apiKey=AIza...
projectId=your-project
senderId=000000000000
```

Without the file the app builds with push off. Each host then needs that project's service-account key: `enclos app push key <file>`. enclos's [push setup guide](https://github.com/victorbonnet/enclos/blob/main/docs/push-setup.md) goes through every step: the project, where each value is in `google-services.json`, a key that can only send, and what each failure means.

## License

MIT
