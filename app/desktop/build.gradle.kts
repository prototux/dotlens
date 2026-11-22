plugins {
    id("ne.jvm")
    id("ne.compose")
}

dependencies {
    implementation(projects.ui)
    implementation(projects.platform.desktop)
    implementation(compose.desktop.currentOs)
    implementation(libs.kotlinx.coroutines.swing)
}

compose.desktop {
    application { mainClass = "net.prototux.nothingeven.desktop.MainKt" }
}
