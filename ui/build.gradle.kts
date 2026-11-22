plugins {
    id("ne.kmp")
    id("ne.compose")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(projects.core.features)
            api(compose.runtime)
            api(compose.foundation)
            api(compose.material3)
        }
    }
}
