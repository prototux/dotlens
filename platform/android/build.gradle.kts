// Plain Android library (not KMP): it hosts the liblc3 JNI build, which the KMP Android plugin can't.
plugins { id("dotlens.android.library") }

android {
    namespace = "net.prototux.dotlens.platform.android"
    compileSdk = 37
    // The NDK installed on the build machine; CI must install the same one.
    ndkVersion = "28.2.13676358"
    defaultConfig {
        minSdk = 31
        // Phones and the x86_64 emulator. 32-bit ABIs are left out (few Android 12+ devices need them).
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }
    // liblc3 + the JNI shim, shared with :platform:desktop (which builds it with build_host.sh).
    externalNativeBuild {
        cmake {
            path = file("../native/lc3/CMakeLists.txt")
            version = "3.22.1"
        }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    // OsmAnd's navigation API (src/main/aidl, decision D28); AGP 8+ leaves AIDL off by default.
    buildFeatures { aidl = true }
}

dependencies {
    api(projects.core.features)
    api(projects.device.g1)
    api(projects.device.g2)
    // Ring DFU (dfu/NordicRingDfu.kt, decision D3); BSD-3-Clause.
    implementation(libs.nordic.dfu)
    // JVM unit tests of the pure adapter logic (no Android runtime). kotlin-test-junit is named explicitly
    // because Android unit tests run on JUnit 4 and the test-framework inference is a KMP/JVM plugin feature.
    testImplementation(kotlin("test-junit"))
    testImplementation(libs.kotlinx.coroutines.test)
}

tasks.withType<Test>().configureEach { maxHeapSize = "1g" }
