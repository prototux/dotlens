pluginManagement {
    includeBuild("build-logic")
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositories { google(); mavenCentral() }
}
rootProject.name = "dotlens"
enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")

include(
    ":core:link", ":core:device", ":core:features", ":core:providers", ":core:net", ":core:data", ":core:sim",
    ":device:g1", ":device:g2",
    ":ui",
    ":platform:android", ":platform:desktop",
    ":app:android", ":app:desktop",
    ":tools:capture", ":tools:cli",
)
