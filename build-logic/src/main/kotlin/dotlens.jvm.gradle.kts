// Desktop-only (JVM) module: tools and the desktop platform layer.
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins { id("org.jetbrains.kotlin.jvm") }

kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }
java { targetCompatibility = JavaVersion.VERSION_17; sourceCompatibility = JavaVersion.VERSION_17 }
dependencies { testImplementation(kotlin("test")) }
tasks.withType<Test>().configureEach { maxHeapSize = "1g" }
