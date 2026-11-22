package net.prototux.nothingeven.platform.android.ble

import net.prototux.nothingeven.core.link.Advert
import net.prototux.nothingeven.core.link.BdAddr
import net.prototux.nothingeven.core.link.R1Scan
import net.prototux.nothingeven.core.link.ScanFilter
import net.prototux.nothingeven.device.g2.protocol.G2Gatt
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.uuid.Uuid

class AdvertGateTest {
    private val g2 = ScanFilter(namePrefixes = setOf(G2Gatt.NAME_PREFIX))
    private val right = Advert(G2Chars.ADDR, "Even G2_32_R_D4DE80", -60)

    @Test
    fun racingResultsForOneLensFireExactlyOnce() {
        // g2cc fix 18: single results and batches on several threads before anyone stops the scan.
        val gate = AdvertGate(g2)
        val admitted = AtomicInteger()
        val go = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(8)
        repeat(8) {
            pool.execute {
                go.await()
                repeat(500) { if (gate.admit(right.copy(rssi = -50 - it % 20))) admitted.incrementAndGet() }
            }
        }
        go.countDown()
        pool.shutdown()
        assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS))
        assertEquals(1, admitted.get())
    }

    @Test
    fun aNamelessFirstSightingDoesNotHideTheDevice() {
        val gate = AdvertGate(g2)
        assertFalse(gate.admit(right.copy(name = null)))
        assertTrue(gate.admit(right))
        assertFalse(gate.admit(right))
        assertTrue(gate.admit(Advert(BdAddr.of("02:00:00:B2:CD:51"), "Even G2_32_L_D4DE80", -62)))
        assertFalse(gate.admit(Advert(BdAddr.of("11:22:33:44:55:66"), "Speaker", -40)))
    }

    @Test
    fun theRingScanIsNameOnlySoTheRadioSeesEveryAdvert() {
        // The R1's advertised services are unverified, so nothing is filtered in the radio (screen-on scans only).
        assertEquals(RadioFilter.None, radioFilterOf(R1Scan.FILTER))
        val gate = AdvertGate(R1Scan.FILTER)
        val ring = Advert(BdAddr.of("02:00:00:B2:CD:60"), "Even R1_6A2F", -70)
        assertFalse(gate.admit(right), "a lens is not a ring")
        assertFalse(gate.admit(ring.copy(name = null)))
        assertTrue(gate.admit(ring))
        assertFalse(gate.admit(ring))
    }

    @Test
    fun oneCriterionKindGoesToTheRadio() {
        val svc = Uuid.parse("0000fe59-0000-1000-8000-00805f9b34fb")
        assertEquals(RadioFilter.None, radioFilterOf(g2))
        assertEquals(RadioFilter.Services(setOf(svc)), radioFilterOf(g2.copy(services = setOf(svc))))
        assertEquals(
            RadioFilter.Addresses(setOf(G2Chars.ADDR)),
            radioFilterOf(ScanFilter(services = setOf(svc), addresses = setOf(G2Chars.ADDR))),
        )
    }
}
