plugins { id("ne.kmp") }

kotlin {
    sourceSets {
        commonMain.dependencies { api(projects.core.link) }
    }
}
