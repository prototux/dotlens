// Shared Kotlin Multiplatform module: common code compiled for desktop (JVM) and Android.
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("com.android.kotlin.multiplatform.library")
}

kotlin {
    jvm { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }
    android {
        // :core:link -> net.prototux.nothingeven.core.link
        namespace = "net.prototux.nothingeven." + project.path.removePrefix(":").replace(':', '.').replace('-', '_')
        compileSdk = 37
        minSdk = 31
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }
    sourceSets {
        commonTest.dependencies { implementation(kotlin("test")) }
    }
}
