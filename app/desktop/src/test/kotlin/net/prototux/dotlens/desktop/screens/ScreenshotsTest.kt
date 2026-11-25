package net.prototux.nothingeven.desktop.screens

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.util.concurrent.Executors
import kotlin.coroutines.CoroutineContext
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.link.LinkState
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.model.AppSettings
import net.prototux.nothingeven.ui.model.DarkMode
import net.prototux.nothingeven.ui.model.ThemeId
import net.prototux.nothingeven.ui.shell.AppShell
import net.prototux.nothingeven.ui.shell.Navigator
import net.prototux.nothingeven.ui.shell.ScreenModels
import net.prototux.nothingeven.ui.theme.AppTheme
import net.prototux.nothingeven.ui.shell.Route
import org.jetbrains.skia.EncodedImageFormat

/**
 * Renders every screen on the pre-paired simulator offscreen (no display needed), in each theme, light and dark,
 * at a phone size (412x915 dp) and a desktop size (1280x800 dp), as `<theme>-<mode>-<screen>-<size>.png` under
 * the directory in `NE_SCREENS`. Without that variable it does nothing, so the normal test run stays fast:
 * `NE_SCREENS=/some/dir ./gradlew :app:desktop:test --tests '*ScreenshotsTest*'`. `NE_SCREENS_THEMES=even,material`
 * renders only those themes (a whole run can outgrow a 5 GB build cap).
 */
@OptIn(ExperimentalComposeUiApi::class)
class ScreenshotsTest {
    private enum class Size(val width: Int, val height: Int, val density: Float) {
        Phone(412, 915, 2f),
        Desktop(1280, 800, 1f),
    }

    @Test
    fun everyScreenInEveryTheme() {
        val out = System.getenv(ENV)?.let(Path::of) ?: return
        Files.createDirectories(out)
        val graph = SimGraph.create(createTempDirectory("ne-screens"))
        // One thread for the scenes, their recompositions and the screens' models: a scene is not thread safe, and
        // a recomposition resumed on another thread during a render corrupted the layout tree.
        val ui = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        try {
            runBlocking(ui) {
                withTimeout(READY) { graph.devices.glasses.first { s -> Lens.entries.all { s.links[it] == LinkState.Ready } } }
                for (theme in themes()) for (mode in listOf(DarkMode.Light, DarkMode.Dark)) for (size in Size.entries) {
                    assertTrue(shootAll(graph, out, theme, mode, size, ui) > Route.entries.size)
                }
            }
        } finally {
            graph.close()
            ui.close()
        }
    }

    /** Each first-run step, then every route; one scene per theme, mode and size so the models live on. */
    private suspend fun shootAll(graph: SimGraph, out: Path, theme: ThemeId, mode: DarkMode, size: Size, ui: CoroutineContext): Int {
        set(graph) { it.copy(theme = theme, darkMode = mode) }
        val scope = CoroutineScope(SupervisorJob() + ui)
        val models = ScreenModels(graph, scope)
        val navigator = Navigator()
        val scene = ImageComposeScene(
            width = (size.width * size.density).toInt(),
            height = (size.height * size.density).toInt(),
            density = Density(size.density),
            coroutineContext = ui,
        ) {
            // NothingEvenApp's body, with the models held here so the first-run flow can be driven.
            val settings by graph.settings.settings.collectAsState()
            AppTheme(settings.theme, settings.darkMode, settings.dynamicColor) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { AppShell(models, navigator) }
            }
        }
        val prefix = "${theme.name.lowercase()}-${mode.name.lowercase()}"
        val suffix = size.name.lowercase()
        var written = 0
        try {
            models.firstRun.restart()
            // The steps depend on the platform's permissions (none on the desktop): read them once derived.
            val steps = withTimeout(SETTLE) { models.firstRun.state.first { it.active } }.steps
            for (step in steps) {
                write(scene, out.resolve("$prefix-firstrun${steps.indexOf(step) + 1}${step.name.lowercase()}-$suffix.png"))
                written++
                models.firstRun.next()
            }
            // The flow's state is derived asynchronously: wait for it to close after its last step.
            withTimeout(SETTLE) { models.firstRun.state.first { !it.active } }
            for (route in Route.entries) {
                // From the tab's root, as a user would reach it (back leads to the hub, not the previous shot).
                navigator.open(route.tab.root)
                navigator.open(route)
                write(scene, out.resolve("$prefix-${route.name.lowercase()}-$suffix.png"))
                written++
            }
        } finally {
            scene.close()
            scope.cancel()
        }
        return written
    }

    private fun themes(): List<ThemeId> {
        val picked = System.getenv(THEMES_ENV)?.split(',')?.map { it.trim().lowercase() }?.filter { it.isNotEmpty() } ?: return ThemeId.entries
        return ThemeId.entries.filter { it.name.lowercase() in picked }
    }

    private suspend fun set(graph: SimGraph, edit: (AppSettings) -> AppSettings) {
        val r = graph.settings.update(edit)
        assertTrue(r is Outcome.Ok, "settings: $r")
    }

    /** A few frames apart, so flows collected by the screens and their first effects have landed. */
    private suspend fun write(scene: ImageComposeScene, file: Path) {
        // A slow or stuck frame names its screen here before the test times out.
        Files.writeString(file.resolveSibling(PROGRESS), "${file.fileName}\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND)
        var image = scene.render(clock)
        repeat(FRAMES) {
            delay(FRAME_GAP_MS)
            clock += FRAME_NANOS
            image = scene.render(clock)
        }
        val png = requireNotNull(image.encodeToData(EncodedImageFormat.PNG)) { "PNG encoding failed for $file" }
        Files.write(file, png.bytes)
    }

    private var clock = 0L

    private companion object {
        const val ENV = "NE_SCREENS"
        const val THEMES_ENV = "NE_SCREENS_THEMES"
        const val PROGRESS = "progress.log"
        val READY = 30.seconds
        val SETTLE = 5.seconds
        const val FRAMES = 4
        const val FRAME_GAP_MS = 60L
        const val FRAME_NANOS = 500_000_000L
    }
}
