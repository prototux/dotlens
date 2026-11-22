plugins {
    id("ne.jvm")
    application
}

dependencies { implementation(projects.tools.capture) }
application { mainClass = "net.prototux.nothingeven.cli.MainKt" }
