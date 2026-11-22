package net.prototux.nothingeven.cli.hwcheck

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.Pairing
import net.prototux.nothingeven.core.device.PairingStore
import net.prototux.nothingeven.core.sim.GlassesSim
import net.prototux.nothingeven.core.sim.SimWorld

/**
 * `ne hwcheck` end to end on the simulated G2 (real driver, real time, a short hold): the scan finds the pair,
 * both lenses connect, the pushes reach the simulated glasses, and the report passes with the addresses shortened.
 */
class HwCheckOnSimTest {
    private class Wearer(private val walk: Boolean = false) : Prompter {
        val questions = mutableListOf<String>()
        val lines = mutableListOf<String>()

        override fun say(line: String) {
            synchronized(lines) { lines += line }
        }

        override fun confirm(question: String): Answer {
            questions += question
            return if ("walk out of range" in question) (if (walk) Answer.Yes else Answer.No) else Answer.Yes
        }

        override fun pause(message: String) = Unit

        override fun choose(question: String, count: Int): Int = 1

        fun transcript(): String = synchronized(lines) { lines.joinToString("\n") }
    }

    private class MemoryPairing : PairingStore {
        var saved: Pairing? = null
        override suspend fun load(): Pairing? = saved
        override suspend fun save(pairing: Pairing) { saved = pairing }
        override suspend fun clear() { saved = null }
    }

    private val options = HwCheckOptions(hold = 3.seconds, scan = 3.seconds, connectTimeout = 30.seconds, statusEvery = 1.seconds)

    @Test
    fun aHealthyPairPassesEveryStepAndTheReportShortensTheAddresses() = runBlocking {
        val simScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val world = SimWorld(simScope)
        val glasses = GlassesSim(world)
        val wearer = Wearer()
        val pairing = MemoryPairing()
        val file = Files.createTempFile("hwcheck", ".json")
        try {
            val code = HwCheck(options, wearer, { world.central() }, pairing, file).check()

            val report = Files.readString(file)
            assertEquals(0, code, wearer.transcript())
            assertTrue("\"result\": \"pass\"" in report, report)
            assertTrue(glasses.left.addr.toString() !in report && glasses.right.addr.toString() !in report, report)
            assertTrue("XX:XX:XX:XX:" + glasses.right.addr.toString().takeLast(5) in report, report)
            assertTrue(glasses.view.value.notifications.shown.any { "hwcheck 2" in it }, "second notification on the glasses")
            assertTrue(glasses.view.value.dashboard.schedule.values.any { it.title.startsWith("hwcheck ") }, "calendar item on the glasses")
            // The wearer agreed to save the scanned pair for the desktop app.
            assertEquals(glasses.right.addr, pairing.saved?.lenses?.get(Lens.Right))
        } finally {
            simScope.cancel()
            Files.deleteIfExists(file)
        }
    }

    @Test
    fun noGlassesInRangeEndsWithTheSetupCodeAndSaysWhatToCheck() = runBlocking {
        val simScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val world = SimWorld(simScope)
        val wearer = Wearer()
        val file = Files.createTempFile("hwcheck", ".json")
        try {
            val code = HwCheck(options, wearer, { world.central() }, null, file).check()

            assertEquals(HwCheck.EXIT_SETUP, code)
            val report = Files.readString(file)
            assertTrue("\"result\": \"fail\"" in report, report)
            assertTrue("official Even app" in report, report)
        } finally {
            simScope.cancel()
            Files.deleteIfExists(file)
        }
    }
}
