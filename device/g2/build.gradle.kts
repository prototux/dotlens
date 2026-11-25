plugins {
    id("dotlens.kmp")
    id("dotlens.wire")
}

// G2 protocol: generated from proto/g2 (re-extracted from the Even app, see tools/re).
wire {
    sourcePath { srcDir(rootProject.file("proto/g2")) }
    kotlin {}
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(projects.core.device)
            api(libs.wire.runtime)
        }
        commonTest.dependencies { implementation(libs.kotlinx.coroutines.test) }
    }
}
