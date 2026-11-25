package net.prototux.nothingeven.desktop

import net.prototux.nothingeven.ui.graph.BackendMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DesktopOptionsTest {
    @Test
    fun parsesFlags() {
        assertEquals(DesktopOptions(), DesktopOptions.parse(emptyArray()))
        assertEquals(DesktopOptions(mode = BackendMode.Simulator, verbose = true), DesktopOptions.parse(arrayOf("--sim", "-v")))
        assertEquals(true, DesktopOptions.parse(arrayOf("--help"))?.help)
        assertNull(DesktopOptions.parse(arrayOf("--sim", "--bogus")))
    }
}
