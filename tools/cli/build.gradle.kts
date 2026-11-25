plugins {
    id("dotlens.jvm")
    application
}

dependencies {
    implementation(projects.tools.capture)
    // `dotlens sim-demo` runs the G2 driver against the simulator.
    implementation(projects.core.sim)
    // `dotlens sim-features` runs the P2 features through the FeatureHost against the simulator.
    implementation(projects.core.features)
    // `dotlens sim-ai` and `dotlens ask` use the app's Even AI wiring (providers from config.toml, the lapin link).
    implementation(projects.ui)
    // `dotlens ask` reads API keys from the desktop secret store (D9).
    implementation(projects.platform.desktop)
    // `dotlens sim-ai`'s fake STT and LLM servers (approved Ktor stack; a dev tool, never shipped in the apps).
    implementation(libs.ktor.client.mock)
}
application {
    mainClass = "net.prototux.dotlens.cli.MainKt"
    applicationName = "dotlens"
}

// `ne`, this tool's name before the rename to DotLens (D59), stays as an alias in the installed tool.
tasks.named<Sync>("installDist") {
    // A plain File captured by the action (no script reference), so the configuration cache can store it.
    val alias = destinationDir.resolve("bin/ne")
    doLast {
        alias.writeText("#!/bin/sh\n# `ne` was this tool's name before the rename to DotLens (D59).\nexec \"$(dirname \"$(readlink -f \"$0\")\")/dotlens\" \"$@\"\n")
        alias.setExecutable(true)
    }
}
