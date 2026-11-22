plugins { id("ne.jvm") }

dependencies {
    api(projects.core.features)
    api(projects.device.g2)
    implementation(libs.bluez.dbus)
    // Found by dbus-java through ServiceLoader at runtime (decision I22).
    runtimeOnly(libs.dbus.java.transport.junixsocket)
    testImplementation(libs.kotlinx.coroutines.test)
}
