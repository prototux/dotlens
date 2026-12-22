plugins { id("dotlens.jvm") }

dependencies {
    api(projects.core.features)
    api(projects.device.g1)
    api(projects.device.g2)
    implementation(libs.bluez.dbus)
    // Found by dbus-java through ServiceLoader at runtime (decision I22).
    runtimeOnly(libs.dbus.java.transport.junixsocket)
    testImplementation(libs.kotlinx.coroutines.test)
}

// liblc3 + the JNI shim (platform/native/lc3) for the host JVM, compiled with the system C compiler and bundled
// as a resource; Lc3Jni copies it to a temp file and loads it. Linux x86_64 only: elsewhere the task is skipped
// and the app uses the desktop microphone.
val buildLc3Host by tasks.registering(Exec::class) {
    description = "Compiles libnelc3.so (liblc3 JNI) for linux-x86_64 with the system cc."
    val source = rootProject.layout.projectDirectory.dir("platform/native/lc3")
    val out = layout.buildDirectory.dir("lc3")
    val linuxX64 = System.getProperty("os.name") == "Linux" && System.getProperty("os.arch") in setOf("amd64", "x86_64")
    inputs.dir(source)
    outputs.dir(out)
    onlyIf("the host is Linux x86_64") { linuxX64 }
    // jni.h comes from the JDK running Gradle; the JNI ABI is the same for every JDK.
    environment("JAVA_HOME", providers.systemProperty("java.home").get())
    commandLine("sh", source.file("build_host.sh").asFile.path, out.get().file("native/linux-x86_64/libnelc3.so").asFile.path)
}

sourceSets { main { resources.srcDir(buildLc3Host) } }
