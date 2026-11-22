plugins {
    id("ne.kmp")
    id("ne.serialization")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(projects.core.net)
            api(projects.core.data)
            implementation(libs.kotlinx.serialization.json)
        }
        commonTest.dependencies {
            implementation(libs.ktor.client.mock)
            implementation(libs.kotlinx.coroutines.test)
        }
    }
}
