package net.prototux.dotlens.desktop

import java.nio.file.Path
import net.prototux.dotlens.platform.desktop.AppDirs

/** `$XDG_DATA_HOME/dotlens`, else `~/.local/share/dotlens` (XDG Base Directory spec). */
internal fun dataDir(env: (String) -> String? = System::getenv): Path = AppDirs(env).data

/** `$XDG_CONFIG_HOME/dotlens/config.toml`, else `~/.config/dotlens/config.toml` (D25; same as `dotlens ask`). */
internal fun configFile(env: (String) -> String? = System::getenv): Path = AppDirs(env).configFile

/** `$XDG_STATE_HOME/dotlens`, else `~/.local/state/dotlens`: window geometry and other UI state. */
internal fun stateDir(env: (String) -> String? = System::getenv): Path = AppDirs(env).state
