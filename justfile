tool := "tools/uniffi-bindgen/Cargo.toml"

fmt:
    cargo fmt --all -- --check
    cargo fmt --manifest-path {{tool}} -- --check

clippy:
    cargo clippy --locked --all-targets --all-features -- -D warnings
    cargo clippy --locked --manifest-path {{tool}} --all-targets -- -D warnings

test:
    cargo test --locked --all-features

# The app's crates with no exception, then the binding generator with its own
# (cargo-deny reads the deny.toml next to each manifest)
deny:
    cargo deny check
    cargo deny --manifest-path {{tool}} check

# Both workspaces must use the same uniffi: the generated bindings must match
# the library's scaffolding
uniffi-versions:
    sh scripts/check-uniffi-versions.sh

snow-zeroize:
    python3 scripts/check-snow-zeroize.py

# The release order check and the emulator binding, on canned answers: no
# GitHub API, adb, emulator or device
script-tests:
    bash scripts/test-release-version.sh
    sh scripts/test-run-instrumented-tests.sh

# The Rust core for the app's ABIs, and its Kotlin bindings
core-android:
    sh scripts/build-core-android.sh

# Needs the Android SDK and NDK, and cargo-ndk
android: core-android
    cd android && ./gradlew --no-daemon :app:assembleDebug :app:testDebugUnitTest :app:lintDebug

# Draws the design screens (android/app/src/test/.../screenshots) to PNGs in
# android/app/build/screenshots, which git ignores, and lists them. No phone,
# emulator or browser: Robolectric draws them on the JVM (docs/design-screens.md).
# Needs what `just android` needs
screenshots: core-android
    rm -rf android/app/build/screenshots
    cd android && ./gradlew --no-daemon -Penclos.screenshots :app:testDebugUnitTest --tests '*.screenshots.*'
    find "$PWD/android/app/build/screenshots" -name '*.png' | sort

ci: snow-zeroize script-tests fmt clippy test deny uniffi-versions
