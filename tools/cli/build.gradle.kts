plugins {
    id("ne.jvm")
    application
}

dependencies {
    implementation(projects.tools.capture)
    // `ne sim-demo` runs the G2 driver against the simulator.
    implementation(projects.core.sim)
}
application {
    mainClass = "net.prototux.nothingeven.cli.MainKt"
    applicationName = "ne"
}
