plugins { id("ne.kmp") }

kotlin {
    sourceSets {
        commonMain.dependencies { api(projects.device.g2) }
        commonTest.dependencies { implementation(libs.kotlinx.coroutines.test) }
    }
}
