plugins {
    id("dotlens.kmp")
    id("dotlens.serialization")
}

// Firmware signing/hashing uses the JDK crypto, identical on both targets; one directory compiled into each
// (not common metadata, which sees no JDK), as in :core:net.
val jvmAndroidSources = "src/jvmAndroidMain/kotlin"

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
        jvmMain { kotlin.srcDir(jvmAndroidSources) }
        androidMain { kotlin.srcDir(jvmAndroidSources) }
        commonTest.dependencies {
            implementation(libs.ktor.client.mock)
            implementation(libs.kotlinx.coroutines.test)
        }
    }
}
