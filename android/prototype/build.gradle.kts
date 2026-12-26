plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
}

kotlin { jvmToolchain(21) }

android {
    namespace = "io.github.victorbonnet.enclos.prototype"
    compileSdk = 37
    compileSdkMinor = 2
    defaultConfig {
        applicationId = "io.github.victorbonnet.enclos.prototype"
        minSdk = 28
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"
    }
    buildFeatures { compose = true }
}

android.sourceSets["main"].java.srcDir("../app/src/main/kotlin/io/github/victorbonnet/enclos/ui")

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.activity.compose)
    sourceSets["main"].java.srcDir("../app/src/main/kotlin/io/github/victorbonnet/enclos/ui")
}
