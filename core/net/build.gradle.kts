plugins { id("ne.kmp") }

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(libs.ktor.client.core)
            implementation(libs.ktor.client.okhttp)
        }
        commonTest.dependencies { implementation(libs.ktor.client.mock) }
    }
}
