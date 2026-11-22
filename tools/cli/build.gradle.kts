plugins {
    id("ne.jvm")
    application
}

dependencies {
    implementation(projects.tools.capture)
    // `ne sim-demo` runs the G2 driver against the simulator.
    implementation(projects.core.sim)
    // `ne sim-features` runs the P2 features through the FeatureHost against the simulator.
    implementation(projects.core.features)
}
application {
    mainClass = "net.prototux.nothingeven.cli.MainKt"
    applicationName = "ne"
}
