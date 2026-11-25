plugins {
    id("dotlens.kmp")
    id("dotlens.serialization")
    id("dotlens.sqldelight")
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
            implementation(libs.sqldelight.coroutines)
        }
        jvmMain {
            kotlin.srcDir(jvmAndroidSources)
            dependencies { implementation(libs.sqldelight.sqlite) }
        }
        androidMain {
            kotlin.srcDir(jvmAndroidSources)
            dependencies { implementation(libs.sqldelight.android) }
        }
        commonTest.dependencies { implementation(libs.kotlinx.coroutines.test) }
    }
}

sqldelight {
    databases {
        create("DotLensDatabase") {
            packageName.set("net.prototux.dotlens.core.data.db")
        }
    }
}
