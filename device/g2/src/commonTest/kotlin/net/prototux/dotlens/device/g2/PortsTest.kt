package net.prototux.nothingeven.device.g2

import g2.dashboard.DashboardDataPackage
import g2.dashboard.WeatherType
import g2.evenhub.EvenHub_Cmd_List
import g2.evenhub.evenhub_main_msg_ctx
import g2.g2_setting.Device_Respond_Flag
import g2.g2_setting.Device_Respond_To_App
import g2.g2_setting.G2SettingPackage
import g2.g2_setting.g2_settingCommandId
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.CalendarItem
import net.prototux.nothingeven.core.device.DashboardWidget
import net.prototux.nothingeven.core.device.GlassesNotification
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.NotificationApp
import net.prototux.nothingeven.core.device.NotificationDisplay
import net.prototux.nothingeven.core.device.NotificationPort
import g2.notification.NotificationDataPackage
import g2.notification.eNotificationCommandId
import net.prototux.nothingeven.device.g2.protocol.NotificationMessages
import net.prototux.nothingeven.device.g2.frame.toHex
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.SettingChange
import net.prototux.nothingeven.core.link.LinkMode
import net.prototux.nothingeven.device.g2.link.StepOutcome
import net.prototux.nothingeven.device.g2.ports.G2DashboardPort
import net.prototux.nothingeven.device.g2.ports.G2NotificationPort
import net.prototux.nothingeven.device.g2.ports.G2SettingsPort
import net.prototux.nothingeven.device.g2.ports.G2TextPort
import net.prototux.nothingeven.device.g2.protocol.FileService
import net.prototux.nothingeven.device.g2.protocol.ServiceTable
import net.prototux.nothingeven.device.g2.protocol.SettingMessages
import net.prototux.nothingeven.device.g2.transport.G2Reply
import net.prototux.nothingeven.device.g2.transport.ReplyKey

class PortsTest {
    private val now = Instant.fromEpochSeconds(1_700_000_000) // Tue 2023-11-14 22:13:20 UTC
    private val clock = object : Clock {
        override fun now() = this@PortsTest.now
    }
    private val utc = { _: Instant -> 0.hours }
    private val timeout = 1.seconds

    // --- notifications -----------------------------------------------------------------------------

    private val note = GlassesNotification(5, "org.chat", "Chat", "Ann", "hello", now)

    @Test
    fun notificationIsAThreePhaseFileTransferOnTheRightLens() = runTest {
        val t = FakeTransport()
        assertEquals(PortResult.Ok, G2NotificationPort(t, utc, timeout).notify(note))
        assertEquals(
            listOf(ServiceTable.FILE_CMD, ServiceTable.FILE_CMD, ServiceTable.FILE_DATA, ServiceTable.FILE_CMD),
            t.sent.map { it.request.sid },
        )
        assertEquals(
            listOf(ReplyKey.FilePhase(0), ReplyKey.None, ReplyKey.FilePhase(1), ReplyKey.FilePhase(2)),
            t.sent.map { it.request.reply },
        )
        assertTrue(t.sent.all { it.request.lens == Lens.Right })
        val content = t.sent[2].payload
        assertContentEquals(FileService.start(FileService.TYPE_NOTIFICATION, content), t.sent[0].payload)
        assertTrue("\"date\":\"20231114T221320\"" in content.decodeToString())
    }

    @Test
    fun failedPhaseStopsTheTransfer() = runTest {
        val t = FakeTransport { s ->
            val phase = (s.request.reply as? ReplyKey.FilePhase)?.phase
            if (phase == FileService.PHASE_DATA) FakeTransport.reply(s.request.sid, byteArrayOf(1, 2)) else FakeTransport.ack(s)
        }
        val result = assertIs<PortResult.Rejected>(G2NotificationPort(t, utc, timeout).notify(note))
        assertEquals(2, result.code)
        assertEquals(3, t.sent.size, "CHECK is not sent after a DATA_CRC_ERR")
    }

    @Test
    fun aTimeoutHoldsTheNextTransferOnlyUntilLateAcksAreOver() = runTest {
        val t = FakeTransport { G2Reply.TimedOut }
        val port = G2NotificationPort(t, utc, timeout, testScheduler.timeSource)
        assertIs<PortResult.Rejected>(port.notify(note))
        t.respond = { FakeTransport.ack(it) }
        val before = testScheduler.currentTime
        // A stable link never reconnects, so waiting for a revive would block notifications for good.
        assertEquals(PortResult.Ok, port.notify(note))
        assertEquals(1 + 4, t.sent.size)
        val waited = testScheduler.currentTime - before
        assertEquals(G2NotificationPort.LATE_ACK_WINDOW.inWholeMilliseconds, waited, "acks carry no id: a late one must have passed first")
    }

    @Test
    fun aReviveEndsTheLateAckWaitAtOnce() = runTest {
        val t = FakeTransport { G2Reply.TimedOut }
        val port = G2NotificationPort(t, utc, timeout, testScheduler.timeSource)
        assertIs<PortResult.Rejected>(port.notify(note))
        t.respond = { FakeTransport.ack(it) }
        assertEquals(StepOutcome.Skipped("no whitelist set"), port.reviveWhitelist(Lens.Right))
        val before = testScheduler.currentTime
        assertEquals(PortResult.Ok, port.notify(note))
        assertEquals(before, testScheduler.currentTime, "a new connection has no late acks")
    }

    @Test
    fun whitelistKeepsEnabledAppsAlwaysListsOurOwnIdAndIsRevived() = runTest {
        val t = FakeTransport()
        val port = G2NotificationPort(t, utc, timeout)
        val apps = listOf(NotificationApp("org.a", "A", true), NotificationApp("org.b", "B", false))
        assertEquals(PortResult.Ok, port.setAllowed(apps))
        // The whitelist switch (SID 4 cmd 3, whitelist on), then the file.
        val ctrl = NotificationDataPackage.ADAPTER.decode(t.sent[0].payload)
        assertEquals(eNotificationCommandId.NOTIFICATION_WHITELIST_CTRL, ctrl.commandId)
        assertEquals(0, ctrl.whitelistCtrl!!.whitelistDisable)
        val file = t.sent[3].payload.decodeToString()
        assertTrue("org.a" in file && "org.b" !in file, file)
        assertTrue("\"id\":\"${NotificationPort.OWN_APP_ID}\"" in file, "the test notification must pass: $file")
        assertContentEquals(FileService.start(FileService.TYPE_WHITELIST, t.sent[3].payload), t.sent[1].payload)
        t.sent.clear()
        assertEquals(StepOutcome.Passed, port.reviveWhitelist(Lens.Right))
        assertEquals(5, t.sent.size)
        assertEquals(PortResult.Rejected(null, "the glasses keep at most 99 apps"),
            port.setAllowed(List(100) { NotificationApp("a$it", "A", true) }))
    }

    @Test
    fun allAppsDisablesTheGlassesWhitelistAndIsRevived() = runTest {
        val t = FakeTransport()
        val port = G2NotificationPort(t, utc, timeout)
        assertEquals(PortResult.Ok, port.allowAllApps())
        t.sent.clear()
        assertEquals(StepOutcome.Passed, port.reviveWhitelist(Lens.Right))
        val ctrl = NotificationDataPackage.ADAPTER.decode(t.sent.single().payload)
        assertEquals(1, ctrl.whitelistCtrl!!.whitelistDisable)
    }

    @Test
    fun theControlTurnsNotificationsOnAndMatchesTheOfficialBytes() = runTest {
        // even-g2-protocol test_notification_enable_matches_app_bytes: 08 01 10 33 1a 06 08 01 10 01 18 05.
        assertEquals("080110331a06080110011805", NotificationMessages.control(0x33, NotificationDisplay()).toHex())
        val t = FakeTransport()
        val port = G2NotificationPort(t, utc, timeout)
        assertEquals(StepOutcome.Passed, port.reviveControl(Lens.Right))
        assertEquals(StepOutcome.Skipped("notifications are driven on the right lens"), port.reviveControl(Lens.Left))
        assertEquals(PortResult.Ok, port.setDisplay(NotificationDisplay(autoDisplay = false, displaySeconds = 9, doNotDisturb = true)))
        val ctrl = NotificationDataPackage.ADAPTER.decode(t.sent.last().payload).ctrl!!
        assertEquals(listOf(1, 0, 9, 1), listOf(ctrl.notifEnable, ctrl.autoDispEnable, ctrl.dispTime, ctrl.avoidDisturbEnable))
        assertEquals(ServiceTable.NOTIFICATION, t.sent.last().request.sid)
        assertEquals(StepOutcome.Passed, port.reviveControl(Lens.Right))
        assertEquals(9, NotificationDataPackage.ADAPTER.decode(t.sent.last().payload).ctrl!!.dispTime, "the setting is kept for revives")
    }

    @Test
    fun anUnansweredControlDoesNotFailTheRevive() = runTest {
        val t = FakeTransport { G2Reply.TimedOut }
        assertEquals(StepOutcome.Passed, G2NotificationPort(t, utc, timeout).reviveControl(Lens.Right))
    }

    @Test
    fun filePhasesTimeOutFromTheirFirstWrite() = runTest {
        val t = FakeTransport()
        G2NotificationPort(t, utc, timeout).notify(note)
        assertTrue(t.sent.filter { it.request.timeout != null }.all { it.request.timeoutFromWrite })
    }

    // --- dashboard ---------------------------------------------------------------------------------

    private fun schedules(t: FakeTransport) = t.sent.map {
        DashboardDataPackage.ADAPTER.decode(it.payload).dashboardReceive!!.bashboardConfig!!.widgetComponents!!.schedule!!
    }

    @Test
    fun calendarPushesAFullSlotSetOfUpcomingEvents() = runTest {
        val t = FakeTransport()
        val port = G2DashboardPort(t, clock, utc, timeout)
        val events = listOf(
            CalendarItem("Later", now + 30.hours, null),
            CalendarItem("Past", now - 3.hours, now - 2.hours),
            CalendarItem("Soon", now + 0.5.hours, now + 1.hours, "Room 1"),
        )
        assertEquals(PortResult.Ok, port.push(listOf(DashboardWidget.Calendar(events))))
        val slots = schedules(t)
        assertEquals(listOf(2, 2), slots.map { it.scheduleTotal })
        assertEquals(listOf(0, 1), slots.map { it.scheduleNum })
        assertEquals(listOf("Soon", "Later"), slots.map { it.schedule!!.title })
        assertEquals("22:43", slots[0].schedule!!.time)
        assertEquals("Thu 04:13", slots[1].schedule!!.time)
        assertEquals("Room 1", slots[0].schedule!!.location)
        assertEquals((now + 1.hours).epochSeconds.toInt(), slots[0].schedule!!.endTimestamp)
    }

    @Test
    fun emptyCalendarClearsTheSchedule() = runTest {
        val t = FakeTransport()
        assertEquals(PortResult.Ok, G2DashboardPort(t, clock, utc, timeout).push(listOf(DashboardWidget.Calendar(emptyList()))))
        val slot = schedules(t).single()
        assertEquals(0, slot.scheduleTotal)
        assertNull(slot.schedule)
    }

    @Test
    fun weatherGoesOutBeforeTheCalendarWithAFloatTemperature() = runTest {
        val t = FakeTransport()
        val port = G2DashboardPort(t, clock, utc, timeout)
        val widgets = listOf(DashboardWidget.Calendar(emptyList()), DashboardWidget.Weather(21.5, "Heavy rain"))
        assertEquals(PortResult.Ok, port.push(widgets))
        val weather = DashboardDataPackage.ADAPTER.decode(t.sent[0].payload)
            .dashboardReceive!!.bashboardConfig!!.statusComponents!!.weather!!
        assertEquals(21.5f, weather.temperature)
        assertEquals(WeatherType.WEATHER_HEAVY_RAIN, weather.type)
        assertEquals(now.toEpochMilliseconds(), weather.updateTime, "epoch ms")
        assertEquals("Heavy rain", weather.weatherStatusString)
        assertEquals(2, t.sent.size)
        val schedule = DashboardDataPackage.ADAPTER.decode(t.sent[1].payload).dashboardReceive!!.bashboardConfig!!.widgetComponents!!.schedule!!
        assertEquals(0, schedule.scheduleTotal, "then the schedule clear")
    }

    @Test
    fun glassesRequestIsAnsweredWithTheirMagic() = runTest {
        val t = FakeTransport()
        G2DashboardPort(t, clock, utc, timeout).answer(glassesMagic = 0x50, packageId = 1)
        assertEquals(0x50, t.sent.single().msgId)
        assertEquals(ReplyKey.None, t.sent.single().request.reply)
    }

    // --- settings ----------------------------------------------------------------------------------

    @Test
    fun acceptedSettingUpdatesTheState() = runTest {
        val t = FakeTransport()
        val port = G2SettingsPort(t, timeout)
        assertEquals(PortResult.Ok, port.apply(SettingChange.Brightness(42, auto = false)))
        // One oneof member per message: auto off, then the level.
        val (auto, level) = t.sent
        assertContentEquals(SettingMessages.autoBrightness(auto.msgId, false), auto.payload)
        assertContentEquals(SettingMessages.brightnessLevel(level.msgId, 42), level.payload)
        assertEquals(42, port.settings.value?.brightness)
        assertEquals(false, port.settings.value?.autoBrightness)
    }

    @Test
    fun autoBrightnessSendsOnlyTheSwitch() = runTest {
        val t = FakeTransport()
        val port = G2SettingsPort(t, timeout)
        assertEquals(PortResult.Ok, port.apply(SettingChange.Brightness(42, auto = true)))
        assertContentEquals(SettingMessages.autoBrightness(t.sent.single().msgId, true), t.sent.single().payload)
        assertEquals(true, port.settings.value?.autoBrightness)
        assertNull(port.settings.value?.brightness)
    }

    @Test
    fun parameterErrorIsRejectedAndLeavesTheState() = runTest {
        val t = FakeTransport { s ->
            val error = G2SettingPackage(
                commandId = g2_settingCommandId.DeviceRespondToAPP,
                magicRandom = s.msgId,
                deviceRespondToApp = Device_Respond_To_App(receiveFlag = Device_Respond_Flag.DEVICE_RESPOND_PARAMETER_ERROR),
            )
            FakeTransport.reply(ServiceTable.G2_SETTING, error.encode())
        }
        val port = G2SettingsPort(t, timeout)
        assertIs<PortResult.Rejected>(port.apply(SettingChange.SilentMode(true)))
        assertNull(port.settings.value)
    }

    // --- text --------------------------------------------------------------------------------------

    @Test
    fun textLaunchesAPageThenUpdatesItThenShutsItDown() = runTest {
        val t = FakeTransport()
        val modes = mutableListOf<LinkMode>()
        val port = G2TextPort(t, timeout) { modes += it }
        assertEquals(PortResult.Ok, port.show("one"))
        assertEquals(PortResult.Ok, port.show("two"))
        assertTrue(port.pageUp)
        assertEquals(PortResult.Ok, port.clear())
        val cmds = t.sent.map { evenhub_main_msg_ctx.ADAPTER.decode(it.payload).Cmd }
        assertEquals(
            listOf(
                EvenHub_Cmd_List.APP_REQUEST_CREATE_STARTUP_PAGE_PACKET,
                EvenHub_Cmd_List.APP_UPDATE_TEXT_DATA_PACKET,
                EvenHub_Cmd_List.APP_REQUEST_SHUTDOWN_PAGE_PACKET,
            ),
            cmds,
        )
        assertEquals(listOf(LinkMode.Hub, LinkMode.Native), modes)
        assertNull(port.probe(), "no probe frame without a page")
    }

    @Test
    fun probeRepushesTheLiveText() = runTest {
        val t = FakeTransport()
        val port = G2TextPort(t, timeout) {}
        port.show("live")
        val probe = port.probe()!!
        val text = evenhub_main_msg_ctx.ADAPTER.decode(probe.build(9)).TextUpgrade!!
        assertEquals("live", text.Content)
    }
}
