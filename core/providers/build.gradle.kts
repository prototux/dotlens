plugins {
    id("ne.kmp")
    id("ne.serialization")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(projects.core.net)
            api(projects.core.data)
            // api: LlmProvider, AssistantBackend and DeviceTools carry JsonObject.
            api(libs.kotlinx.serialization.json)
            // ICS TZID and floating times, RSS dates (approved stack, D3).
            implementation(libs.kotlinx.datetime)
        }
        commonTest.dependencies {
            implementation(libs.ktor.client.mock)
            implementation(libs.kotlinx.coroutines.test)
        }
    }
}
