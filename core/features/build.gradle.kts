plugins { id("dotlens.kmp") }

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(projects.core.device)
            api(projects.core.providers)
            api(projects.core.data)
        }
        commonTest.dependencies { implementation(libs.kotlinx.coroutines.test) }
    }
}
