package net.prototux.dotlens.desktop

import java.nio.file.Path
import java.nio.file.Paths

/** `$XDG_DATA_HOME/dotlens`, else `~/.local/share/dotlens` (XDG Base Directory spec). */
internal fun dataDir(env: (String) -> String? = System::getenv): Path {
    val base = env("XDG_DATA_HOME")?.takeIf { it.isNotBlank() }?.let { Paths.get(it) }
        ?: Paths.get(System.getProperty("user.home"), ".local", "share")
    return base.resolve("dotlens")
}

/** `$XDG_CONFIG_HOME/dotlens/config.toml`, else `~/.config/dotlens/config.toml` (D25; same as `ne ask`). */
internal fun configFile(env: (String) -> String? = System::getenv): Path {
    val base = env("XDG_CONFIG_HOME")?.takeIf { it.isNotBlank() }?.let { Paths.get(it) }
        ?: Paths.get(System.getProperty("user.home"), ".config")
    return base.resolve("dotlens").resolve("config.toml")
}

/** `$XDG_STATE_HOME/dotlens`, else `~/.local/state/dotlens`: window geometry and other UI state. */
internal fun stateDir(env: (String) -> String? = System::getenv): Path {
    val base = env("XDG_STATE_HOME")?.takeIf { it.isNotBlank() }?.let { Paths.get(it) }
        ?: Paths.get(System.getProperty("user.home"), ".local", "state")
    return base.resolve("dotlens")
}
