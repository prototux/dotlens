package net.prototux.dotlens.device.g2.navigate

import g2.common.eErrorCode
import g2.navigation.Navigation_Cmd_list
import g2.navigation.compass_info_msg
import g2.navigation.max_map_msg
import g2.navigation.navigation_main_msg_ctx
import g2.navigation.os_select_location_msg
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.dotlens.core.device.Lens
import net.prototux.dotlens.core.device.PortResult
import net.prototux.dotlens.core.device.navigate.Destination
import net.prototux.dotlens.core.device.navigate.Gray4Image
import net.prototux.dotlens.core.device.navigate.Guidance
import net.prototux.dotlens.core.device.navigate.NavigationRequest
import net.prototux.dotlens.core.device.navigate.TurnSign
import net.prototux.dotlens.device.g2.FakeTransport
import net.prototux.dotlens.device.g2.transport.G2Reply
import net.prototux.dotlens.device.g2.transport.ReplyKey
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class G2NavigationPortTest {
    private fun port(t: FakeTransport, offset: Int = 0) = G2NavigationPort(t, 1.seconds, sleep = { delay(it) }, signOffset = { offset })

    private fun FakeTransport.decoded() = sent.map { navigation_main_msg_ctx.ADAPTER.decode(it.payload) }

    private val guidance = Guidance(TurnSign.SlightRight, "100 m", "Turn slightly right onto Rue de Rivoli", "7 min", "701 m", "13:07", "4.9 km/h")

    @Test
    fun guidanceIsBasicInfoWithTheTableCodeShiftedByTheOffset() = runTest {
        val t = FakeTransport()
        assertEquals(PortResult.Ok, port(t, offset = 1).guidance(guidance))

        val sent = t.decoded().single()
        assertEquals(Navigation_Cmd_list.APP_SEND_BASIC_INFO, sent.cmd)
        val info = sent.info!!
        // SlightRight is 4 in the table (the [O] capture showed sign 4 for a slight turn); +1 offset.
        assertEquals(5, info.directionSignIndex)
        assertEquals("100 m", info.distance)
        assertEquals("7 min", info.spendTime)
        assertEquals("701 m", info.remainDistance)
        assertEquals("13:07", info.etaTime)
        assertEquals(1, info.navigateWorkMethod)
        assertEquals(G2NavigationPort.SID, t.sent.single().request.sid)
        assertEquals(Lens.Right, t.sent.single().request.lens)
    }

    @Test
    fun textsAreCutToTheGlassesSlotWithoutSplittingACharacter() {
        val long = "é".repeat(40) // 80 B of UTF-8
        val cut = NavigationMessages.fit(long)
        assertTrue(cut.encodeToByteArray().size <= NavigationMessages.TEXT_BYTES)
        assertEquals("é".repeat(31), cut)
        assertEquals("short", NavigationMessages.fit("short"))
    }

    @Test
    fun anEmptyDestinationListIsLocationNoneAndFavouritesGetTheirIcon() = runTest {
        val t = FakeTransport()
        val p = port(t)
        p.destinations(emptyList())
        p.destinations(listOf(Destination("Home", favorite = true), Destination("10 Downing Street, London, SW1A 2AA, United Kingdom", favorite = false)))

        val (none, list) = t.decoded()
        assertEquals(Navigation_Cmd_list.APP_RESPONSE_LOCATION_NONE, none.cmd)
        assertEquals(Navigation_Cmd_list.APP_RESPONSE_LOCATION_LIST, list.cmd)
        assertEquals(2, list.list!!.listNum)
        assertEquals(listOf(1, 0), list.list!!.locationIconIndex)
        assertEquals(NavigationMessages.NAME_CHARS, list.list!!.locationName[1].length)
    }

    @Test
    fun anOverviewMapGoesOutAsOneSessionOfFragmentsThatReassembleToTheBmp() = runTest {
        val t = FakeTransport()
        val size = MapFragments.OVERVIEW
        val img = Gray4Image(size.width, size.height, ByteArray(size.width * size.height) { (it % 16).toByte() })

        assertEquals(PortResult.Ok, port(t).overviewMap(img))

        val maps = t.decoded().map { it.maxMapData!! }
        val bmp = Bmp4.encode(img)
        assertEquals((bmp.size + MapFragments.OVERVIEW_FRAGMENT_BYTES - 1) / MapFragments.OVERVIEW_FRAGMENT_BYTES, maps.size)
        assertEquals(maps.indices.toList(), maps.map { it.mapFragmentIndex })
        assertEquals(setOf(1), maps.map { it.mapSessionId }.toSet())
        assertTrue(maps.all { it.mapTotalSize == bmp.size && it.mapFragmentPacketSize == it.mapRawData.size })
        assertTrue(maps.all { it.mapRawData.size <= MapFragments.OVERVIEW_FRAGMENT_BYTES })
        val joined = maps.fold(ByteArray(0)) { acc, m -> acc + m.mapRawData.toByteArray() }
        assertContentEquals(bmp, joined)
    }

    @Test
    fun aRejectedFragmentStopsTheMap() = runTest {
        val t = FakeTransport { s ->
            val sent = navigation_main_msg_ctx.ADAPTER.decode(s.payload)
            if (sent.maxMapData?.mapFragmentIndex == 1) {
                val echo = navigation_main_msg_ctx(
                    cmd = sent.cmd, magicRandom = s.msgId, maxMapData = max_map_msg(errorCode = eErrorCode.INVALID_LENGTH),
                )
                FakeTransport.reply(G2NavigationPort.SID, echo.encode())
            } else {
                FakeTransport.ack(s)
            }
        }
        val size = MapFragments.OVERVIEW
        val r = port(t).overviewMap(Gray4Image(size.width, size.height, ByteArray(size.width * size.height)))

        assertIs<PortResult.Rejected>(r)
        assertEquals(eErrorCode.INVALID_LENGTH.value, r.code)
        assertEquals(2, t.sent.size)
    }

    @Test
    fun theMiniMapFitsOneMessageAndCarriesTheRotation() = runTest {
        val t = FakeTransport()
        val size = MapFragments.MINI
        port(t).miniMap(Gray4Image(size.width, size.height, ByteArray(size.width * size.height)), rotationDeg = -90)

        val mini = t.decoded().single().miniMapData!!
        assertEquals(270, mini.rotationAngle)
        assertEquals(Bmp4.size(size.width, size.height), mini.mapSize)
        assertEquals(1, mini.miniMapBorderEn)
    }

    @Test
    fun rightLensNotifiesBecomeRequests() = runTest {
        val p = port(FakeTransport())
        val got = async { p.requests.take(3).toList() }
        runCurrent()

        p.onInbound(Lens.Right, true, navigation_main_msg_ctx(cmd = Navigation_Cmd_list.OS_NOTIFY_MENU_STARTUP_REQUEST_LOCATION_LIST))
        // The left lens's copy and replies are not requests.
        p.onInbound(Lens.Left, true, navigation_main_msg_ctx(cmd = Navigation_Cmd_list.OS_NOTIFY_EXIT))
        p.onInbound(Lens.Right, false, navigation_main_msg_ctx(cmd = Navigation_Cmd_list.OS_NOTIFY_EXIT))
        p.onInbound(
            Lens.Right, true,
            navigation_main_msg_ctx(
                cmd = Navigation_Cmd_list.OS_NOTIFY_LOCATION_SELECTED,
                selectIndex = os_select_location_msg(locationName = "Home", locationIndex = 2),
            ),
        )
        p.onInbound(Lens.Right, true, navigation_main_msg_ctx(cmd = Navigation_Cmd_list.OS_NOTIFY_COMPASS_CHANGED, compassMsg = compass_info_msg(compassIndex = 90)))

        assertEquals(
            listOf(NavigationRequest.DestinationsWanted, NavigationRequest.DestinationPicked(2, "Home"), NavigationRequest.Compass(90)),
            got.await(),
        )
    }

    @Test
    fun heartbeatsRunOnlyWhileASessionIsOpen() = runTest {
        val t = FakeTransport()
        val p = port(t)
        val runner = launch { p.run() }
        fun beats() = t.decoded().count { it.cmd == Navigation_Cmd_list.APP_SEND_HEARTBEAT_CMD }

        advanceTimeBy(G2NavigationPort.HEARTBEAT * 2 + 1.seconds)
        assertEquals(0, beats())

        p.start()
        advanceTimeBy(G2NavigationPort.HEARTBEAT * 2)
        assertEquals(2, beats())
        assertTrue(t.sent.filter { navigation_main_msg_ctx.ADAPTER.decode(it.payload).cmd == Navigation_Cmd_list.APP_SEND_HEARTBEAT_CMD }
            .all { it.request.reply == ReplyKey.None })

        // The wearer leaves Navigate on the glasses.
        p.onInbound(Lens.Right, true, navigation_main_msg_ctx(cmd = Navigation_Cmd_list.OS_NOTIFY_EXIT))
        advanceTimeBy(G2NavigationPort.HEARTBEAT * 3)
        assertEquals(2, beats())
        runner.cancel()
    }

    @Test
    fun aStartThatIsNotAnsweredLeavesNoSessionOpen() = runTest {
        val t = FakeTransport { G2Reply.TimedOut }
        val p = port(t)
        assertIs<PortResult.Rejected>(p.start())
        val runner = launch { p.run() }
        advanceTimeBy(G2NavigationPort.HEARTBEAT * 2 + 1.seconds)
        assertEquals(1, t.sent.size)
        runner.cancel()
    }

    @Test
    fun theHeartbeatStopsWithTheLink() = runTest {
        val t = FakeTransport()
        val p = port(t)
        backgroundScope.launch { p.run() }
        p.start()
        t.respond = { G2Reply.Failed(PortResult.NotConnected) }
        delay(120.seconds)
        assertEquals(1, t.decoded().count { it.cmd == Navigation_Cmd_list.APP_SEND_HEARTBEAT_CMD })
    }
}
