package net.prototux.nothingeven.device.g2

import g2.dashboard.DashboardDataPackage
import g2.dashboard.DashboardSendToApp
import g2.dashboard.DeviceRequestNewsUpgrade
import g2.dashboard.DeviceResponseClearAllDataMsg
import g2.dashboard.eDashboardCommandId
import g2.dashboard.sNewsWidget
import g2.dashboard.sNewsWidgetApplyNews
import g2.dashboard.sWidgetComponent
import g2.evenhub.EvenHub_Cmd_List
import g2.evenhub.OsEventTypeList
import g2.evenhub.SendDeviceEvent
import g2.evenhub.Sys_ItemEvent
import g2.evenhub.evenhub_main_msg_ctx
import g2.g2_setting.DeviceSendInfoToAPP
import g2.g2_setting.G2SettingPackage
import g2.g2_setting.g2_settingCommandId
import g2.onboarding.OnboardingDataPackage
import g2.onboarding.OnboardingEvent
import g2.onboarding.eOnboardingCommandId
import g2.onboarding.eOnboardingEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.DashboardWidget
import net.prototux.nothingeven.core.device.ForwardedInput
import net.prototux.nothingeven.core.device.GlassesEvent
import net.prototux.nothingeven.core.device.GlassesStatus
import net.prototux.nothingeven.core.device.Headline
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.UnknownFrame
import net.prototux.nothingeven.core.device.UnknownLog
import net.prototux.nothingeven.device.g2.events.InboundRouter
import net.prototux.nothingeven.device.g2.frame.AaFrame
import net.prototux.nothingeven.device.g2.frame.AaMessage
import net.prototux.nothingeven.device.g2.ports.G2DashboardPort
import net.prototux.nothingeven.device.g2.ports.G2SettingsPort
import net.prototux.nothingeven.device.g2.ports.G2TextPort
import net.prototux.nothingeven.device.g2.protocol.G2Decoder
import net.prototux.nothingeven.device.g2.protocol.ServiceTable

/** Glasses-initiated native traffic: silent mode, wear, dashboard requests, long press. */
class InboundRouterNativeTest {
    private val clock = object : Clock {
        override fun now() = Instant.fromEpochSeconds(1_700_000_000)
    }
    private val status = MutableStateFlow(GlassesStatus())
    private val transport = FakeTransport()
    private val settings = G2SettingsPort(transport, Duration.INFINITE)
    private val dashboard = G2DashboardPort(transport, clock, { 0.hours }, Duration.INFINITE)
    private val events = mutableListOf<GlassesEvent>()
    private val router = InboundRouter(
        status = status,
        settings = settings,
        text = G2TextPort(transport, Duration.INFINITE) {},
        dashboard = dashboard,
        unknownLog = object : UnknownLog {
            override suspend fun record(frame: UnknownFrame) = Unit
        },
        emit = { events += it },
        setMode = {},
        wallClock = clock,
        monotonic = clock,
        log = {},
    )

    private suspend fun feed(sid: Int, payload: ByteArray) =
        router.route(Lens.Right, G2Decoder.decode(AaMessage(AaFrame.TYPE_RSP, 0, sid, AaFrame.FLAG_NOTIFY, payload)))

    private fun silentReport(on: Int) = G2SettingPackage(
        commandId = g2_settingCommandId.DeviceSendToAPP,
        magicRandom = 7,
        deviceSendInfoToApp = DeviceSendInfoToAPP(silentModeSwitch = on),
    ).encode()

    @Test
    fun silentModeReportsReachTheSettings() = runTest {
        feed(ServiceTable.G2_SETTING, silentReport(1))
        assertEquals(true, settings.settings.value?.silentMode)
        // A oneof member is on the wire even when 0, so "off" is a report too.
        feed(ServiceTable.G2_SETTING, silentReport(0))
        assertEquals(false, settings.settings.value?.silentMode)
    }

    @Test
    fun wearStatusIsEmittedAndKept() = runTest {
        val wear = OnboardingDataPackage(
            commandId = eOnboardingCommandId.EVENT,
            magicRandom = 3,
            event = OnboardingEvent(event = eOnboardingEvent.GLS_WEAR_STATUS, eventParam = 1),
        )
        feed(ServiceTable.ONBOARDING, wear.encode())
        assertEquals(listOf<GlassesEvent>(GlassesEvent.Wear(true)), events)
        assertEquals(true, status.value.wearing)
    }

    @Test
    fun longPressIsForwardedAsItsRawCodeUntilForwardedInputNamesIt() = runTest {
        val press = evenhub_main_msg_ctx(
            Cmd = EvenHub_Cmd_List.OS_NOITY_EVENT_TO_APP_PACKET,
            DevEvent = SendDeviceEvent(SysEvent = Sys_ItemEvent(EventType = OsEventTypeList.LONG_PRESS_EVENT)),
        )
        feed(ServiceTable.EVENHUB, press.encode())
        assertEquals(listOf<GlassesEvent>(ForwardedInput.Other(9)), events)
    }

    @Test
    fun aNewsApplyIsAnsweredThenServed() = runTest {
        dashboard.push(listOf(DashboardWidget.News(listOf(Headline("One", "Src")))))
        transport.sent.clear()
        backgroundScope.launch { dashboard.serveGlassesRequests() }
        val apply = DashboardDataPackage(
            commandId = eDashboardCommandId.APP_Respond,
            magicRandom = 0x33,
            appReceive = DashboardSendToApp(
                packageId = 1,
                widgetComponents = sWidgetComponent(news = sNewsWidget(applyEvent = sNewsWidgetApplyNews(requiredCount = 5, requiredStartId = 1))),
            ),
        )
        feed(ServiceTable.DASHBOARD, apply.encode())
        runCurrent()
        assertEquals(0x33, transport.sent.first().msgId, "cmd 4 with the glasses' magic")
        assertEquals(listOf(4, 7, 9), transport.sent.map { it.command })
    }

    @Test
    fun aNewsUpgradeRequestRefillsTheNews() = runTest {
        dashboard.push(listOf(DashboardWidget.News(listOf(Headline("One", "Src")))))
        transport.sent.clear()
        backgroundScope.launch { dashboard.serveGlassesRequests() }
        val upgrade = DashboardDataPackage(
            commandId = eDashboardCommandId.DEV_REQUEST_NEWS_UPGRADE,
            magicRandom = 9,
            ReqNewsUpgrade = DeviceRequestNewsUpgrade(cmd = 1),
        )
        feed(ServiceTable.DASHBOARD, upgrade.encode())
        runCurrent()
        assertEquals(listOf(7, 9), transport.sent.map { it.command })
    }

    @Test
    fun theClearAllResponseIsSignalled() = runTest {
        val cleared = async { dashboard.clearAll() }
        runCurrent()
        val done = DashboardDataPackage(
            commandId = eDashboardCommandId.DEV_RESPONSE_CLEAR_ALL_DATA,
            magicRandom = 12,
            RespClearAllData = DeviceResponseClearAllDataMsg(cmd = 1),
        )
        feed(ServiceTable.DASHBOARD, done.encode())
        runCurrent()
        assertTrue(cleared.isCompleted)
        assertEquals(0L, testScheduler.currentTime)
    }
}
