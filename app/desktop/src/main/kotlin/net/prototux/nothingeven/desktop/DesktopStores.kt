package net.prototux.nothingeven.desktop

import java.nio.file.Path
import java.nio.file.Paths

/** `$XDG_DATA_HOME/nothingeven`, else `~/.local/share/nothingeven` (XDG Base Directory spec). */
internal fun dataDir(env: (String) -> String? = System::getenv): Path {
    val base = env("XDG_DATA_HOME")?.takeIf { it.isNotBlank() }?.let { Paths.get(it) }
        ?: Paths.get(System.getProperty("user.home"), ".local", "share")
    return base.resolve("nothingeven")
}
