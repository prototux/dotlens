plugins { id("dotlens.kmp") }

kotlin {
    sourceSets {
        commonMain.dependencies { api(projects.core.link) }
        commonTest.dependencies { implementation(libs.kotlinx.coroutines.test) }
    }
}
