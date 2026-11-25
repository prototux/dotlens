plugins {
    id("dotlens.jvm")
    id("dotlens.compose")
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
    application {
        mainClass = "net.prototux.dotlens.desktop.MainKt"
        // The test kit's app image (scripts/build-test-kit.sh). All JDK modules, because the default jlink set
        // lacks java.sql, which sqlite-jdbc needs, and a missing module only shows at run time.
        nativeDistributions {
            packageName = "dotlens"
            packageVersion = "0.1.0"
            includeAllModules = true
            linux { iconFile.set(project.file("src/main/resources/icon.png")) }
        }
    }
}
