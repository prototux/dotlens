plugins {
    id("ne.kmp")
    id("ne.serialization")
}

// File-backed stores use java.nio.file, compiled into both the JVM and the Android target from one
// directory (a source set shared by the two would be compiled as common metadata, without the JDK).
val jvmAndroidSources = "src/jvmAndroidMain/kotlin"

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(projects.core.device)
            api(libs.kotlinx.coroutines.core)
            implementation(libs.ktoml.core)
            implementation(libs.kotlinx.serialization.json)
        }
        jvmMain { kotlin.srcDir(jvmAndroidSources) }
        androidMain { kotlin.srcDir(jvmAndroidSources) }
        commonTest.dependencies { implementation(libs.kotlinx.coroutines.test) }
    }
}
