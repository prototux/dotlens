plugins {
    id("dotlens.kmp")
    id("dotlens.compose")
}

kotlin {
    // Compose resources (the OFL fonts) are packaged as Android assets; the KMP library plugin needs this.
    android { androidResources { enable = true } }

    sourceSets {
        commonMain.dependencies {
            api(projects.core.features)
            api(compose.runtime)
            api(compose.foundation)
            api(compose.material3)
            implementation(compose.components.resources)
        }
        commonTest.dependencies {
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.ktor.client.mock)
        }
    }
}

compose.resources {
    publicResClass = false
    packageOfResClass = "net.prototux.dotlens.ui.resources"
}
