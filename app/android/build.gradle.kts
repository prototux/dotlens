plugins {
    id("ne.android.app")
}

android {
    namespace = "net.prototux.nothingeven"
    compileSdk = 37
    defaultConfig {
        applicationId = "net.prototux.nothingeven"
        minSdk = 31
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    buildFeatures { compose = true }
}

dependencies {
    implementation(projects.ui)
    implementation(projects.platform.android)
    // The Devices screen's simulator toggle.
    implementation(projects.core.sim)
    implementation(libs.androidx.activity.compose)
    testImplementation(kotlin("test-junit"))
}
