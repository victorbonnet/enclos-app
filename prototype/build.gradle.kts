plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
}

kotlin { jvmToolchain(21) }

android {
    namespace = "io.github.victorbonnet.enclos.prototype"
    compileSdk = 37
    ndkVersion = libs.versions.ndk.get()
    compileSdkMinor = 2
    defaultConfig {
        applicationId = "io.github.victorbonnet.enclos.prototype"
        minSdk = 28
        targetSdk = 37
        versionCode = 1
        versionName = "design-prototype"
    }
    buildFeatures { compose = true }
    // Robolectric reads the merged manifest; same JDK export as the app's unit tests.
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all { it.jvmArgs("--add-exports=java.base/jdk.internal.access=ALL-UNNAMED") }
        }
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    // Test code only: the direct-state launch test on Robolectric.
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.androidx.test.espresso.core)
}

// Keep production screens and their model dependencies out of the fake-data APK.
val sharedUiDirectory = layout.buildDirectory.dir("generated/sources/sharedUi").get().asFile
val syncSharedUi = tasks.register<Sync>("syncSharedUi") {
    from(rootProject.file("app/src/main/kotlin/io/github/victorbonnet/enclos/ui"))
    include("Theme.kt", "Motion.kt", "GlassScaffold.kt")
    into(sharedUiDirectory)
}
// AGP 9 rejects Provider-backed Android source-set dirs; use a static path.
android.sourceSets["main"].kotlin.srcDir(sharedUiDirectory.path)
tasks.named("preBuild") { dependsOn(syncSharedUi) }
