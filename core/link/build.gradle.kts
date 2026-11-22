plugins { id("ne.kmp") }

kotlin {
    sourceSets {
        commonMain.dependencies { api(libs.kotlinx.coroutines.core) }
        commonTest.dependencies { implementation(libs.kotlinx.coroutines.test) }
    }
}
