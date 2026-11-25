package net.prototux.nothingeven.desktop

import java.nio.file.Path
import java.nio.file.Paths

/** `$XDG_DATA_HOME/nothingeven`, else `~/.local/share/nothingeven` (XDG Base Directory spec). */
internal fun dataDir(env: (String) -> String? = System::getenv): Path {
    val base = env("XDG_DATA_HOME")?.takeIf { it.isNotBlank() }?.let { Paths.get(it) }
        ?: Paths.get(System.getProperty("user.home"), ".local", "share")
    return base.resolve("nothingeven")
}

/** `$XDG_CONFIG_HOME/nothingeven/config.toml`, else `~/.config/nothingeven/config.toml` (D25; same as `ne ask`). */
internal fun configFile(env: (String) -> String? = System::getenv): Path {
    val base = env("XDG_CONFIG_HOME")?.takeIf { it.isNotBlank() }?.let { Paths.get(it) }
        ?: Paths.get(System.getProperty("user.home"), ".config")
    return base.resolve("nothingeven").resolve("config.toml")
}

/** `$XDG_STATE_HOME/nothingeven`, else `~/.local/state/nothingeven`: window geometry and other UI state. */
internal fun stateDir(env: (String) -> String? = System::getenv): Path {
    val base = env("XDG_STATE_HOME")?.takeIf { it.isNotBlank() }?.let { Paths.get(it) }
        ?: Paths.get(System.getProperty("user.home"), ".local", "state")
    return base.resolve("nothingeven")
}
