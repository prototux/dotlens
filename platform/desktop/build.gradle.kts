plugins { id("ne.jvm") }

dependencies {
    api(projects.core.features)
    api(projects.device.g2)
    implementation(libs.bluez.dbus)
}
