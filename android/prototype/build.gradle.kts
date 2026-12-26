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
    sourceSets.getByName("main").java.srcDirs("src/main/kotlin", "src/main/theme")
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.activity.compose)
}
