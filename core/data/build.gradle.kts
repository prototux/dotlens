plugins { id("ne.kmp") }

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(libs.kotlinx.coroutines.core)
            implementation(libs.ktoml.core)
        }
    }
}
