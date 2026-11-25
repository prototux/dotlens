package net.prototux.dotlens.desktop.shell

import java.awt.Rectangle
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createTempDirectory
import kotlin.io.path.deleteRecursively
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(kotlin.io.path.ExperimentalPathApi::class)
class WindowGeometryTest {
    private val dir: Path = createTempDirectory("dotlens-window")
    private val laptop = Rectangle(0, 0, 1920, 1080)

    @AfterTest
    fun cleanUp() = dir.deleteRecursively()

    @Test
    fun aPlaceOnAMonitorThatIsGoneIsDroppedButTheSizeKept() {
        val onSecondScreen = WindowGeometry(x = 2500, y = 100, width = 1000, height = 700)
        assertEquals(WindowGeometry(width = 1000, height = 700), onSecondScreen.fitted(listOf(laptop)))
        assertEquals(onSecondScreen, onSecondScreen.fitted(listOf(laptop, Rectangle(1920, 0, 2560, 1440))))
    }

    @Test
    fun theSizeStaysBetweenTheMinimumAndTheLargestScreen() {
        val g = WindowGeometry(x = 10, y = 10, width = 5000, height = 100).fitted(listOf(laptop))
        assertEquals(1920, g.width)
        assertEquals(WindowGeometry.MIN_HEIGHT, g.height)
    }

    @Test
    fun maximisingKeepsTheFloatingGeometryForNextTime() {
        val floating = WindowGeometry(x = 50, y = 60, width = 900, height = 700)
        val maximised = floating.next(floating = false, maximized = true, x = 0, y = 0, width = 1920, height = 1080)
        assertEquals(floating.copy(maximized = true), maximised)
        assertEquals(WindowGeometry(70, 80, 800, 600), maximised.next(floating = true, maximized = false, x = 70, y = 80, width = 800, height = 600))
        assertEquals(floating.copy(width = 800), floating.next(floating = true, maximized = false, x = null, y = null, width = 800, height = 700))
    }

    @Test
    fun theFileRoundTripsAndABrokenOneGivesTheDefaults() {
        val file = dir.resolve("state").resolve("window.properties")
        val log = mutableListOf<String>()
        val memory = WindowMemory(file, log::add)
        assertEquals(WindowGeometry(), memory.load())
        val g = WindowGeometry(x = -20, y = 30, width = 800, height = 600, maximized = true)
        memory.save(g)
        assertEquals(g, memory.load())

        Files.writeString(file, "width=wide\nheight=-3\nx=5\n")
        assertEquals(WindowGeometry(), memory.load())
        Files.writeString(file, "x=\\uZZZZ\n")
        assertEquals(WindowGeometry(), memory.load())
        assertTrue(log.single().contains("not read"))
    }
}
