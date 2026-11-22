plugins {
    id("ne.jvm")
    id("ne.compose")
}

dependencies {
    implementation(projects.ui)
    implementation(projects.platform.desktop)
    // The --sim backend and the Devices screen's simulator mode.
    implementation(projects.core.sim)
    implementation(compose.desktop.currentOs)
    implementation(libs.kotlinx.coroutines.swing)
    testImplementation(libs.kotlinx.coroutines.test)
}

compose.desktop {
    application { mainClass = "net.prototux.nothingeven.desktop.MainKt" }
}
