import java.util.Properties

// AGP 9 compiles Kotlin itself (built-in Kotlin): no Kotlin Android plugin.
plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
}

kotlin {
    jvmToolchain(21)
}

android {
    namespace = "io.github.victorbonnet.enclos"
    // The newest stable SDK platform: platforms;android-37.2
    compileSdk = 37
    ndkVersion = libs.versions.ndk.get()
    compileSdkMinor = 2

    defaultConfig {
        applicationId = "io.github.victorbonnet.enclos"
        // Android 9: StrongBox, for the device key
        minSdk = 28
        targetSdk = 37
        versionCode = 2
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        versionName = "0.1.1"

        // The commit the build was made from, which Settings shows under About:
        // CI names it; a local build, whose files may differ from any commit, does not.
        val commit = System.getenv("ENCLOS_COMMIT").orEmpty()
        require(commit.isEmpty() || Regex("[0-9a-f]{40}").matches(commit)) { "ENCLOS_COMMIT is not a full commit hash" }
        buildConfigField("String", "COMMIT", "\"$commit\"")

        // Firebase's settings for push, kept out of git (docs/adr/0010):
        // the properties file at ENCLOS_FIREBASE_PROPERTIES, else
        // ~/.android/enclos-firebase.properties. Without it every value is
        // empty, and push is off.
        val named = System.getenv("ENCLOS_FIREBASE_PROPERTIES")
        val settings = file(named ?: "${System.getProperty("user.home")}/.android/enclos-firebase.properties")
        val firebase = Properties()
        if (settings.isFile) {
            settings.inputStream().use { firebase.load(it) }
        } else if (named != null) {
            throw GradleException("ENCLOS_FIREBASE_PROPERTIES is set, but $settings is not a file")
        }
        for (name in listOf("applicationId", "apiKey", "projectId", "senderId")) {
            val value = firebase.getProperty(name, "")
            require(value.all { it.isLetterOrDigit() || it in "-_:." }) { "$settings: $name holds characters no Firebase setting has" }
            buildConfigField("String", "FIREBASE_${name.replace(Regex("([A-Z])"), "_$1").uppercase()}", "\"$value\"")
        }
    }

    // Debug builds, on a laptop and in CI, are signed with the project's one
    // debug key, kept out of git (docs/adr/0004), so each installs over the
    // last: the keystore at ENCLOS_DEBUG_KEYSTORE, else
    // ~/.android/enclos-debug.keystore. Without either, the machine's own
    // debug key, which no other build shares.
    signingConfigs {
        getByName("debug") {
            val named = System.getenv("ENCLOS_DEBUG_KEYSTORE")
            val shared = file(named ?: "${System.getProperty("user.home")}/.android/enclos-debug.keystore")
            if (shared.isFile) {
                storeFile = shared
                // Android's debug keystore defaults: the file is what is kept out of git.
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            } else if (named != null) {
                throw GradleException("ENCLOS_DEBUG_KEYSTORE is set, but $shared is not a file")
            }
        }
        // The release key (docs/adr/0022), only when named: no default place
        // and no other key in its stead. Without it a release APK is left
        // unsigned, which no phone installs; CI signs that one in a job of its own.
        System.getenv("ENCLOS_RELEASE_KEYSTORE")?.takeIf { it.isNotEmpty() }?.let { named ->
            val keystore = file(named)
            if (!keystore.isFile) throw GradleException("ENCLOS_RELEASE_KEYSTORE is set, but $keystore is not a file")
            val password = System.getenv("ENCLOS_RELEASE_KEYSTORE_PASSWORD").orEmpty()
            if (password.isEmpty()) throw GradleException("ENCLOS_RELEASE_KEYSTORE is set without ENCLOS_RELEASE_KEYSTORE_PASSWORD")
            create("release") {
                storeFile = keystore
                storeType = "PKCS12"
                storePassword = password
                keyAlias = "enclos-release"
                // PKCS12 has one password for the store and its key.
                keyPassword = password
            }
        }
    }

    buildTypes {
        release {
            isDebuggable = false
            // Not shrunk: UniFFI's bindings reach the core through JNA, by
            // reflection on names R8 would remove or rename, and no keep rules
            // for them have been tried on a phone (docs/adr/0022).
            isMinifyEnabled = false
            isShrinkResources = false
            // Null, so unsigned, when no key is named: never the debug key.
            signingConfig = signingConfigs.findByName("release")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    // Robolectric reads the app's merged manifest and resources.
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            // Robolectric's Android 17 sets a file descriptor's number
            // through the JDK's jdk.internal.access, which the JDK keeps
            // to itself unless exported.
            all {
                it.jvmArgs("--add-exports=java.base/jdk.internal.access=ALL-UNNAMED")
                // `just screenshots` (docs/design-screens.md) draws the
                // screens in src/test/.../screenshots to PNGs in
                // build/screenshots. Without -Penclos.screenshots those
                // tests skip themselves, and a normal test run writes no image.
                if (providers.gradleProperty("enclos.screenshots").isPresent) {
                    it.systemProperty("enclos.screenshots.dir", layout.buildDirectory.dir("screenshots").get().asFile.path)
                    it.systemProperty("roborazzi.test.record", "true")
                    // The images are files Gradle does not track: never skip or cache the run
                    it.outputs.upToDateWhen { false }
                    it.outputs.cacheIf { false }
                }
                // Keep layout assertion details visible in hosted unit-test failures.
                it.testLogging {
                    events("failed")
                    exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
                    showExceptions = true
                    showCauses = true
                    showStackTraces = true
                }
            }
        }
    }
}

// A release's version code rises with each build, so Android takes the newer
// one as an update and refuses an older one: CI derives it from its run number.
// Debug builds keep the fixed one, so any of them installs over any other
// (docs/adr/0004).
androidComponents {
    onVariants(selector().withBuildType("release")) { variant ->
        val named = System.getenv("ENCLOS_VERSION_CODE").orEmpty()
        if (named.isNotEmpty()) {
            val code = named.toIntOrNull()
            // 2,100,000,000 is the highest Google Play takes.
            require(code != null && code in 2..2_100_000_000) { "ENCLOS_VERSION_CODE is not a version code: $named" }
            variant.outputs.forEach { it.versionCode.set(code) }
        }
    }
}

// The app's configurations resolve to the versions written in
// gradle.lockfile, direct and transitive, the lint and Kotlin compiler
// tools included: a locked configuration that would resolve another version
// fails the build. After changing a dependency or a plugin, write the file
// again:
//   ./gradlew :app:dependencies --write-locks
// Dependabot is meant to do so in its own pull requests (not yet seen here).
dependencyLocking {
    lockAllConfigurations()
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.browser)
    implementation(libs.androidx.pdf.viewer)
    implementation(libs.androidx.pdf.document.service)
    implementation(libs.okhttp)
    implementation(libs.zxing.android.embedded)
    implementation(libs.commonmark)
    implementation(libs.commonmark.ext.gfm.tables)
    implementation(libs.commonmark.ext.gfm.strikethrough)
    implementation(libs.commonmark.ext.autolink)
    implementation(libs.firebase.messaging)
    implementation(libs.androidx.fragment)
    implementation(libs.jna) {
        artifact {
            type = "aar"
        }
    }
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    testImplementation(libs.junit)
    testImplementation(libs.json)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.androidx.test.espresso.core)
}
