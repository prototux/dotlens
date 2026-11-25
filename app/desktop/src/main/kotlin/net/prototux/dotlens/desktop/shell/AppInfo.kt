package net.prototux.nothingeven.desktop.shell

/** What the About and Licences dialogs and the debug bundle say about this build. */
internal object AppInfo {
    /** From the jar manifest of a packaged build; a Gradle run has none. */
    val version: String = AppInfo::class.java.`package`?.implementationVersion ?: "development build"

    const val LICENCE = "GPL-3.0-or-later"

    const val SUMMARY = "A self-hostable companion app for the Even Realities G2 glasses and R1 ring. " +
        "Even's cloud stays off unless you turn it on."

    const val WARRANTY = "This program is free software: you can redistribute it and/or modify it under the terms of " +
        "the GNU General Public License as published by the Free Software Foundation, either version 3 of the " +
        "License, or (at your option) any later version. It comes with ABSOLUTELY NO WARRANTY."

    const val NOT_AFFILIATED = "Not affiliated with Even Realities or Nothing Technology."

    /**
     * The main components this app ships with and their licences (keep in step with the build's dependencies;
     * the full texts are in each project and in the source's LICENSE and NOTICE).
     */
    val components: List<Pair<String, String>> = listOf(
        "Kotlin, kotlinx.coroutines, kotlinx.serialization, kotlinx-datetime" to "Apache-2.0",
        "Compose Multiplatform (with Skiko)" to "Apache-2.0",
        "Ktor, OkHttp" to "Apache-2.0",
        "Wire (protocol buffers)" to "Apache-2.0",
        "SQLDelight, sqlite-jdbc" to "Apache-2.0",
        "ktoml" to "MIT",
        "bluez-dbus, dbus-java" to "MIT",
        "junixsocket" to "Apache-2.0",
        "liblc3 (Google)" to "Apache-2.0",
        "Doto, Hanken Grotesk (fonts)" to "OFL-1.1",
    )
}
