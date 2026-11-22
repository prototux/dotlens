plugins { id("ne.kmp") }

// The OkHttp code lives in one directory compiled into both the JVM and the Android target. A source set
// shared by the two would be compiled as common metadata, which sees neither the JDK nor OkHttp.
val jvmAndroidSources = "src/jvmAndroidMain/kotlin"

kotlin {
    sourceSets {
        commonMain.dependencies { api(libs.ktor.client.core) }
        jvmMain {
            kotlin.srcDir(jvmAndroidSources)
            dependencies { implementation(libs.ktor.client.okhttp) }
        }
        androidMain {
            kotlin.srcDir(jvmAndroidSources)
            dependencies { implementation(libs.ktor.client.okhttp) }
        }
        commonTest.dependencies { implementation(libs.ktor.client.mock) }
    }
}
