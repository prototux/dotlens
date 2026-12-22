plugins { id("dotlens.kmp") }

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(projects.device.g1)
            api(projects.device.g2)
        }
        commonTest.dependencies {
            implementation(libs.kotlinx.coroutines.test)
            // EvenAiFeatureOnSimTest drives the Even AI feature against the simulated glasses.
            implementation(projects.core.features)
        }
    }
}
