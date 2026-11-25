package net.prototux.nothingeven.desktop.shell

import java.awt.Rectangle
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.Properties

/**
 * Where the window was, in window units (dp, AWT's user space). [x]/[y] are null when the desktop picks the
 * place. While [maximized], the size and place are the ones to return to.
 */
internal data class WindowGeometry(
    val x: Int? = null,
    val y: Int? = null,
    val width: Int = DEFAULT_WIDTH,
    val height: Int = DEFAULT_HEIGHT,
    val maximized: Boolean = false,
) {
    /**
     * Fits a remembered geometry to today's [screens] (a monitor may be gone): the size is kept between the
     * minimum and the largest screen, the place only if the title bar would still be on a screen.
     */
    fun fitted(screens: List<Rectangle>): WindowGeometry {
        if (screens.isEmpty()) return this
        val w = width.coerceIn(MIN_WIDTH, maxOf(MIN_WIDTH, screens.maxOf { it.width }))
        val h = height.coerceIn(MIN_HEIGHT, maxOf(MIN_HEIGHT, screens.maxOf { it.height }))
        val titleBar = if (x != null && y != null) Rectangle(x, y, minOf(w, GRAB_WIDTH), GRAB_HEIGHT) else null
        val onScreen = titleBar != null && screens.any { it.intersects(titleBar) }
        return copy(x = x.takeIf { onScreen }, y = y.takeIf { onScreen }, width = w, height = h)
    }

    /**
     * The geometry after the window changed: while [floating] its size and place (an unknown place keeps the
     * last one); otherwise only the [maximized] flag, so the floating geometry survives for next time.
     */
    fun next(floating: Boolean, maximized: Boolean, x: Int?, y: Int?, width: Int, height: Int): WindowGeometry = when {
        !floating -> copy(maximized = maximized)
        x == null || y == null -> copy(width = width, height = height, maximized = false)
        else -> WindowGeometry(x, y, width, height, maximized = false)
    }

    fun toProperties(): Properties = Properties().apply {
        x?.let { setProperty(X, it.toString()) }
        y?.let { setProperty(Y, it.toString()) }
        setProperty(WIDTH, width.toString())
        setProperty(HEIGHT, height.toString())
        setProperty(MAXIMIZED, maximized.toString())
    }

    companion object {
        const val DEFAULT_WIDTH = 1100
        const val DEFAULT_HEIGHT = 820

        /** Narrow enough for the phone (tab row) layout, which starts below 720 dp. */
        const val MIN_WIDTH = 420
        const val MIN_HEIGHT = 560

        /** The part of the title bar that must stay reachable to drag the window back. */
        private const val GRAB_WIDTH = 120
        private const val GRAB_HEIGHT = 40

        private const val X = "x"
        private const val Y = "y"
        private const val WIDTH = "width"
        private const val HEIGHT = "height"
        private const val MAXIMIZED = "maximized"

        /** Unreadable or missing values fall back to the defaults, one by one. */
        fun of(p: Properties): WindowGeometry {
            fun int(key: String) = p.getProperty(key)?.trim()?.toIntOrNull()
            val x = int(X)
            val y = int(Y)
            return WindowGeometry(
                x = x.takeIf { y != null },
                y = y.takeIf { x != null },
                width = int(WIDTH)?.takeIf { it > 0 } ?: DEFAULT_WIDTH,
                height = int(HEIGHT)?.takeIf { it > 0 } ?: DEFAULT_HEIGHT,
                maximized = p.getProperty(MAXIMIZED)?.trim() == "true",
            )
        }
    }
}

/**
 * The window geometry in [file] (`$XDG_STATE_HOME/nothingeven/window.properties`): window state, not a
 * setting, so it stays out of config.toml and its export (D25 covers settings). Errors are logged, never thrown.
 */
internal class WindowMemory(private val file: Path, private val log: (String) -> Unit) {
    fun load(): WindowGeometry {
        if (!Files.isRegularFile(file)) return WindowGeometry()
        return try {
            Files.newBufferedReader(file).use { r -> WindowGeometry.of(Properties().apply { load(r) }) }
        } catch (e: IOException) {
            log("window: $file not read (${e.message}); default size")
            WindowGeometry()
        } catch (e: IllegalArgumentException) {
            // A malformed \u escape in the file.
            log("window: $file not read (${e.message}); default size")
            WindowGeometry()
        }
    }

    fun save(geometry: WindowGeometry) {
        try {
            Files.createDirectories(file.toAbsolutePath().parent)
            val tmp = Files.createTempFile(file.toAbsolutePath().parent, ".window", ".tmp")
            try {
                Files.newBufferedWriter(tmp).use { w -> geometry.toProperties().store(w, "NothingEven window geometry") }
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } finally {
                Files.deleteIfExists(tmp)
            }
        } catch (e: IOException) {
            log("window: geometry not saved to $file (${e.message})")
        }
    }
}
