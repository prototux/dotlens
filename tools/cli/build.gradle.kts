plugins {
    id("dotlens.jvm")
    application
}

dependencies {
    implementation(projects.tools.capture)
    // `ne sim-demo` runs the G2 driver against the simulator.
    implementation(projects.core.sim)
    // `ne sim-features` runs the P2 features through the FeatureHost against the simulator.
    implementation(projects.core.features)
    // `ne sim-ai` and `ne ask` use the app's Even AI wiring (providers from config.toml, the lapin link).
    implementation(projects.ui)
    // `ne ask` reads API keys from the desktop secret store (D9).
    implementation(projects.platform.desktop)
    // `ne sim-ai`'s fake STT and LLM servers (approved Ktor stack; a dev tool, never shipped in the apps).
    implementation(libs.ktor.client.mock)
}
application {
    mainClass = "net.prototux.dotlens.cli.MainKt"
    applicationName = "ne"
}
