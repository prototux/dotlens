plugins {
    id("dotlens.kmp")
}

// G1 protocol: plain byte commands over the Nordic UART service, no generated code.
kotlin {
    sourceSets {
        commonMain.dependencies { api(projects.core.device) }
        commonTest.dependencies { implementation(libs.kotlinx.coroutines.test) }
    }
}
