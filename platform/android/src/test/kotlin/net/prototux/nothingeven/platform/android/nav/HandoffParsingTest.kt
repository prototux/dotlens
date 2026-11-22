package net.prototux.nothingeven.platform.android.nav

import net.prototux.nothingeven.core.device.navigate.TurnSign
import net.prototux.nothingeven.core.features.navigate.NavUpdate
import net.prototux.nothingeven.core.providers.nav.LatLon
import net.prototux.nothingeven.core.providers.nav.Place
import net.prototux.nothingeven.core.providers.nav.TravelProfile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HandoffParsingTest {
    @Test
    fun osmAndUpdatesBecomeStepsReroutesAndOneEnd() {
        val g = OsmAndGuidance()
        // Before navigation starts OsmAnd sends -1/-1: nothing to show.
        assertNull(g.update(-1, -1))
        assertEquals(NavUpdate.Step(TurnSign.Left, 230.0, ""), g.update(230, OsmAndTurns.TL))
        assertEquals(NavUpdate.Step(TurnSign.SlightRight, 40.0, ""), g.update(40, OsmAndTurns.TSLR))
        assertEquals(NavUpdate.Rerouting, g.update(35, OsmAndTurns.OFFR))
        assertNull(g.update(52, OsmAndTurns.OFFR)) // still off route: said once
        assertEquals(NavUpdate.Step(TurnSign.RoundaboutCcw, 120.0, ""), g.update(120, OsmAndTurns.RNDB))
        assertEquals(NavUpdate.Ended, g.update(-1, -1))
        assertNull(g.update(-1, -1))
    }

    @Test
    fun everyOsmAndTurnTypeHasAnIcon() {
        val signs = (OsmAndTurns.C..OsmAndTurns.RNLB).filter { it != OsmAndTurns.OFFR }.map { OsmAndTurns.sign(it) }
        assertTrue(signs.all { it != null })
        assertEquals(TurnSign.UTurnCw, OsmAndTurns.sign(OsmAndTurns.TRU))
        assertEquals(TurnSign.RoundaboutCw, OsmAndTurns.sign(OsmAndTurns.RNLB))
        assertNull(OsmAndTurns.sign(99))
    }

    @Test
    fun aLostOsmAndEndsTheTripOnlyWhenOneWasRunning() {
        val g = OsmAndGuidance()
        assertNull(g.lost())
        g.update(100, OsmAndTurns.C)
        assertEquals(NavUpdate.Ended, g.lost())
        assertNull(g.lost())
    }

    @Test
    fun coMapsNavigationNotificationsBecomeSteps() {
        val p = CoMapsParser()
        val n = CoMapsNotification("app.comaps", 12345678, "NAVIGATION", "350 m", "Rue de Rivoli", CoMapsIcons.FINISH)
        assertEquals(NavUpdate.Step(TurnSign.Straight, 350.0, "Rue de Rivoli", distanceText = "350 m"), p.posted(n))

        val left = p.posted(n.copy(title = "1,2 km", icon = 0x10787c1404040404UL.toLong() xor 0b101))
        assertEquals(TurnSign.Left, left?.sign) // 2 bits off: still the left-turn icon
        assertEquals(1200.0, left?.toTurn)
        assertEquals("1,2 km", left?.distanceText)

        // Other apps, other channels, an empty title: not guidance.
        assertNull(p.posted(n.copy(packageName = "com.example.chat")))
        assertNull(p.posted(n.copy(id = 7, channelId = "DOWNLOADS")))
        assertNull(p.posted(n.copy(title = " ")))

        assertTrue(p.removed("app.comaps", 12345678, "NAVIGATION"))
        assertTrue(!p.removed("app.comaps", 12345678, "NAVIGATION")) // once
    }

    @Test
    fun anUnknownIconOrNoIconIsStraight() {
        assertEquals(TurnSign.Straight, CoMapsIcons.sign(null))
        assertEquals(TurnSign.Straight, CoMapsIcons.sign(0x5555555555555555L))
    }

    @Test
    fun distancesInTheUnitsCoMapsWrites() {
        assertEquals(500.0, CoMapsDistance.metres("500 m"))
        assertEquals(1500.0, CoMapsDistance.metres("1.5 km"))
        assertEquals(304.8, CoMapsDistance.metres("1000 ft")!!, 1e-9)
        assertEquals(482.8032, CoMapsDistance.metres("0.3 mi")!!, 1e-9)
        assertEquals(800.0, CoMapsDistance.metres("800 м"))
        assertNull(CoMapsDistance.metres("500 米"))
        assertNull(CoMapsDistance.metres("soon"))
    }

    @Test
    fun aRealIconFingerprintsToItsTurn() {
        // CoMaps' ic_turn_left.webp (xxhdpi) scaled to 16x16, alpha only.
        val left = icon16(
            "00000000000c480f000000000000000000000001249ad220000000000000000000000852cefdea6d4f2805000000000000118beefffffffcf8e18110000000" +
                "0000118beefffffffcfefff8810500000000000852cefdea6e79e1ffe12800000000000001249ad2200279fef84f00000000000000000a3f0d0059fbfb5900" +
                "000000000000000000000059fbfb5900000000000000000000000059fbfb5900000000000000000000000059fbfb5900000000000000000000000059fbfb59" +
                "00000000000000000000000059fbfb5900000000000000000000000059fbfb5900000000000000000000000059fbfb590000000000000000000000005" +
                "7fafa57000000",
        )
        val fp = IconFingerprint.of(16, 16, left)
        assertEquals(0x10787c1404040404L, fp)
        assertEquals(TurnSign.Left, CoMapsIcons.sign(fp))
    }

    @Test
    fun aBarFingerprintsAsStraightWhateverItsColour() {
        // 16x16, an opaque 4 px bar in the middle on transparent; red or white makes no difference.
        val white = IntArray(256) { i -> if (i % 16 in 6..9) 0xFFFFFFFF.toInt() else 0 }
        val red = IntArray(256) { i -> if (i % 16 in 6..9) 0xFFFF0000.toInt() else 0 }
        assertEquals(0x1818181818181818L, IconFingerprint.of(16, 16, white))
        assertEquals(IconFingerprint.of(16, 16, white), IconFingerprint.of(16, 16, red))
        assertEquals(TurnSign.Straight, CoMapsIcons.sign(IconFingerprint.of(16, 16, white)))
    }

    @Test
    fun startLinksFollowTheAppsDocumentedSchemes() {
        val to = Place("Gare de Lyon, Paris", LatLon(48.8443, 2.3744))
        assertEquals("google.navigation:q=48.8443,2.3744", NavLinks.osmAnd(to.position))
        assertEquals(
            "comaps://route?sll=48.85,2.35&saddr=Start&dll=48.8443,2.3744&daddr=Gare%20de%20Lyon%2C%20Paris&type=pedestrian",
            NavLinks.coMaps(LatLon(48.85, 2.35), to, TravelProfile.Foot),
        )
        assertEquals("geo:48.8443,2.3744?q=48.8443,2.3744(Gare%20de%20Lyon%2C%20Paris)", NavLinks.coMaps(null, to, TravelProfile.Car))
        assertEquals("car", NavLinks.osmAndProfile(TravelProfile.Car))
    }

    private fun icon16(alphaHex: String): IntArray {
        require(alphaHex.length == 512) { "${alphaHex.length} hex digits" }
        return IntArray(256) { i -> alphaHex.substring(i * 2, i * 2 + 2).toInt(16) shl 24 or 0xFFFFFF }
    }
}
