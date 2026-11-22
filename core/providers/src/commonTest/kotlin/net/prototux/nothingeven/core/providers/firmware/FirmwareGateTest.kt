package net.prototux.nothingeven.core.providers.firmware

import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.net.FeatureId
import net.prototux.nothingeven.core.net.NetPolicy
import net.prototux.nothingeven.core.net.NetSettings
import net.prototux.nothingeven.core.net.Verdict
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The download gate opens the firmware hosts to the firmware feature only, and only while a grant is live. */
class FirmwareGateTest {
    private val gate = FirmwareDownloadGate()
    private val policy = NetPolicy({ NetSettings(scopedGrant = gate.grant.value) }) { null }
    private val other = FeatureId("even_ai")

    @Test
    fun withoutAGrantEveryFirmwareHostIsBlocked() {
        for (host in FirmwareHosts.ALL) {
            assertEquals(Verdict.BlockedEvenCloud, policy.decide(host, FIRMWARE_FEATURE), host)
        }
    }

    @Test
    fun aGrantOpensOnlyFirmwareHostsToTheFirmwareFeature() = runTest {
        gate.withGrant(FirmwareDownloadConfirmation.fromUser(true)) {
            for (host in FirmwareHosts.ALL) {
                assertEquals(Verdict.Allow, policy.decide(host, FIRMWARE_FEATURE), host)
                // A different feature gets nothing, even for a firmware host.
                assertEquals(Verdict.BlockedEvenCloud, policy.decide(host, other), host)
            }
            // A non-firmware Even host stays blocked even for the firmware feature.
            assertEquals(Verdict.BlockedEvenCloud, policy.decide("api.evenrealities.com", FIRMWARE_FEATURE))
            assertEquals(Verdict.BlockedEvenCloud, policy.decide("evenhub.evenrealities.com", FIRMWARE_FEATURE))
        }
    }

    @Test
    fun theGrantIsClearedAfterTheBlockAndAfterAFailure() = runTest {
        gate.withGrant(FirmwareDownloadConfirmation.fromUser(true)) { }
        assertNull(gate.grant.value)
        runCatching { gate.withGrant(FirmwareDownloadConfirmation.fromUser(true)) { error("boom") } }
        assertNull(gate.grant.value)
        assertEquals(Verdict.BlockedEvenCloud, policy.decide(FirmwareHosts.API, FIRMWARE_FEATURE))
    }

    @Test
    fun noConfirmationRunsNothingAndReturnsNull() = runTest {
        var ran = false
        val result = gate.withGrant(FirmwareDownloadConfirmation.fromUser(false)) { ran = true; 1 }
        assertNull(result)
        assertTrue(!ran)
        assertNull(gate.grant.value)
    }

    @Test
    fun aGrantDoesNotRelaxOfflineMode() = runTest {
        val offline = NetPolicy({ NetSettings(offline = true, scopedGrant = gate.grant.value) }) { null }
        gate.withGrant(FirmwareDownloadConfirmation.fromUser(true)) {
            assertEquals(Verdict.BlockedOffline, offline.decide(FirmwareHosts.API, FIRMWARE_FEATURE))
        }
    }
}
