package net.prototux.dotlens.core.sim.g1

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import net.prototux.dotlens.core.device.AiTrigger
import net.prototux.dotlens.core.device.CalendarItem
import net.prototux.dotlens.core.device.DashboardLayout
import net.prototux.dotlens.core.device.DashboardLook
import net.prototux.dotlens.core.device.DashboardPane
import net.prototux.dotlens.core.device.DashboardPort
import net.prototux.dotlens.core.device.DashboardWidget
import net.prototux.dotlens.core.device.DoubleTapAction
import net.prototux.dotlens.core.device.EvenAiPort
import net.prototux.dotlens.core.device.EvenAiRequest
import net.prototux.dotlens.core.device.ForwardedInput
import net.prototux.dotlens.core.device.GlassesEvent
import net.prototux.dotlens.core.device.GlassesModel
import net.prototux.dotlens.core.device.GlassesNotification
import net.prototux.dotlens.core.device.HeadLevelStep
import net.prototux.dotlens.core.device.Headline
import net.prototux.dotlens.core.device.LanguagePair
import net.prototux.dotlens.core.device.Lens
import net.prototux.dotlens.core.device.NotificationDisplay
import net.prototux.dotlens.core.device.NotificationPort
import net.prototux.dotlens.core.device.OpenResult
import net.prototux.dotlens.core.device.Pairing
import net.prototux.dotlens.core.device.PairingStore
import net.prototux.dotlens.core.device.PortResult
import net.prototux.dotlens.core.device.SettingChange
import net.prototux.dotlens.core.device.SettingsPort
import net.prototux.dotlens.core.device.StockQuote
import net.prototux.dotlens.core.device.SurfaceSpec
import net.prototux.dotlens.core.device.TeleprompterMode
import net.prototux.dotlens.core.device.TeleprompterPort
import net.prototux.dotlens.core.device.TeleprompterRequest
import net.prototux.dotlens.core.device.TeleprompterStart
import net.prototux.dotlens.core.device.TextPort
import net.prototux.dotlens.core.device.TranscribePort
import net.prototux.dotlens.core.device.TranscribeRequest
import net.prototux.dotlens.core.device.TranslatePort
import net.prototux.dotlens.core.device.TranslateRequest
import net.prototux.dotlens.core.device.TurnId
import net.prototux.dotlens.core.device.TurnRef
import net.prototux.dotlens.core.device.UnknownFrame
import net.prototux.dotlens.core.device.UnknownLog
import net.prototux.dotlens.core.device.audio.Lc3Decoder
import net.prototux.dotlens.core.device.audio.Lc3DecoderFactory
import net.prototux.dotlens.core.device.audio.Lc3Params
import net.prototux.dotlens.core.device.audio.MicPort
import net.prototux.dotlens.core.device.conversate.ConversatePort
import net.prototux.dotlens.core.device.navigate.Gray4Image
import net.prototux.dotlens.core.device.navigate.Guidance
import net.prototux.dotlens.core.device.navigate.NavigationPort
import net.prototux.dotlens.core.device.navigate.NavigationRequest
import net.prototux.dotlens.core.device.navigate.TurnSign
import net.prototux.dotlens.core.device.notes.NotePort
import net.prototux.dotlens.core.device.notes.QuickNote
import net.prototux.dotlens.core.device.notes.QuickNotePort
import net.prototux.dotlens.core.link.LinkState
import net.prototux.dotlens.core.link.MonotonicClock
import net.prototux.dotlens.core.sim.SimWorld
import net.prototux.dotlens.device.g1.G1Driver
import net.prototux.dotlens.device.g1.G1DriverConfig
import net.prototux.dotlens.device.g1.G1Op

/** The real G1 driver and link engine against the simulated arms, in virtual time. Not a check of real glasses. */
@OptIn(ExperimentalCoroutinesApi::class)
class G1OnSimTest {
    private class Rig(val world: SimWorld, val glasses: G1Sim, val driver: G1Driver, val events: List<GlassesEvent>)

    private val rigs = mutableListOf<G1Sim>()

    private suspend fun TestScope.connected(prepare: G1Sim.() -> Unit = {}): Rig {
        val world = SimWorld(backgroundScope, testScheduler.timeSource)
        val glasses = G1Sim(world).apply(prepare).also { rigs += it }
        val clock = MonotonicClock(Instant.fromEpochSeconds(1_700_000_000), testScheduler.timeSource)
        val driver = G1Driver(world.central(), paired(glasses), QuietLog, G1DriverConfig({ Duration.ZERO }, clock, clock, lc3 = COUNTING))
        val events = mutableListOf<GlassesEvent>()
        backgroundScope.launch { driver.events.collect { events += it } }
        backgroundScope.launch { driver.run() }
        ready(driver)
        return Rig(world, glasses, driver, events)
    }

    private suspend fun ready(driver: G1Driver) =
        withTimeout(30.seconds) { driver.status.first { s -> Lens.entries.all { s.links[it] == LinkState.Ready } } }

    @AfterTest
    fun nothingTheGlassesWouldChokeOnWasSent() = assertEquals(emptyList(), rigs.flatMap { it.violations })

    private suspend fun G1Driver.text(t: String) = assertEquals(PortResult.Ok, port(TextPort)!!.show(t))

    @Test
    fun connectsKeepsTheLinkAndReportsBatteryFirmwareAndSettings() = runTest {
        val r = connected()
        delay(5.minutes)
        val s = r.driver.status.value
        assertTrue(Lens.entries.all { s.links[it] == LinkState.Ready })
        assertEquals(mapOf(Lens.Left to 77, Lens.Right to 77), s.battery)
        assertEquals(mapOf(Lens.Right to "1.6.6", Lens.Left to "1.6.5"), s.firmware)
        assertEquals(true, s.wearing)
        val left = r.glasses.left.view.value
        assertTrue(left.heartbeats in 30..45, "${left.heartbeats} heartbeats")
        assertTrue("net.prototux.dotlens" in assertNotNull(left.whitelist))
        assertNull(r.glasses.right.view.value.whitelist)
        assertTrue(left.initialised && r.glasses.right.view.value.initialised)
        val read = assertNotNull(r.driver.port(SettingsPort)!!.settings.value)
        assertEquals(listOf<Any?>(50, false, 20, true, 4, 2), listOf(read.brightness, read.autoBrightness, read.headUpAngle, read.wearDetection, read.displayHeight, read.displayDepth))
    }

    @Test
    fun g2OnlyPortsAndSurfacesAreAbsent() = runTest {
        val d = connected().driver
        assertNull(d.port(ConversatePort))
        assertNull(d.port(NotePort))
        assertEquals(OpenResult.Failed(PortResult.Unsupported), d.openSurface(SurfaceSpec("x", emptyList())))
        assertEquals(Lens.entries.toSet(), d.caps.value.primary)
    }

    @Test
    fun aG2PairingIsNotConnected() = runTest {
        val world = SimWorld(backgroundScope, testScheduler.timeSource)
        val g = G1Sim(world)
        G1Driver(world.central(), paired(g, GlassesModel.G2), QuietLog, G1DriverConfig({ Duration.ZERO })).run()
    }

    @Test
    fun textIsShownOnBothArmsAndTapsTurnItsPages() = runTest {
        val r = connected()
        r.driver.text(List(8) { "line $it" }.joinToString("\n"))
        for (arm in listOf(r.glasses.left, r.glasses.right)) assertEquals("line 0\nline 1\nline 2\nline 3\nline 4\n", arm.view.value.text)
        r.glasses.tap(Lens.Right)
        delay(1.seconds)
        assertEquals("line 5\nline 6\nline 7\n", r.glasses.left.view.value.text)
        assertEquals(PortResult.Ok, r.driver.port(TextPort)!!.clear())
        assertNull(r.glasses.right.view.value.text)
        // With nothing to page, a tap is input for whoever listens.
        r.glasses.tap(Lens.Left)
        runCurrent()
        assertEquals<List<GlassesEvent>>(listOf(ForwardedInput.ScrollTop), r.events)
    }

    @Test
    fun textReplacesTheDashboardButNotAnotherApp() = runTest {
        val r = connected()
        r.glasses.lookUp()
        r.driver.text("over the dashboard")
        assertEquals("over the dashboard\n", r.glasses.right.view.value.text)
        r.driver.port(TextPort)!!.clear()
        assertEquals(PortResult.Ok, r.driver.port(TranscribePort)!!.open())
        assertTrue(r.driver.port(TextPort)!!.show("no") is PortResult.Rejected)
    }

    @Test
    fun theTextComesBackAfterOneArmReconnects() = runTest {
        val r = connected()
        r.driver.text("still here")
        r.world.faults.dropLink(r.glasses.right)
        r.driver.status.first { it.links[Lens.Right] != LinkState.Ready }
        ready(r.driver)
        delay(5.seconds)
        assertEquals("still here\n", r.glasses.right.view.value.text)
        assertEquals(2, r.glasses.right.screens.value.count { it == "still here\n" })
    }

    @Test
    fun glassesThatDoNotAckAreReportedNotBelieved() = runTest {
        val r = connected { left.answers = false }
        assertTrue(r.driver.port(TextPort)!!.show("hello") is PortResult.Rejected)
        assertTrue(r.glasses.right.screens.value.isEmpty())
    }

    /** A stranger's message must not reach the firmware's debug commands (nor a script, a caption or a note). */
    @Test
    fun debugCommandsInOutsideTextAreBrokenUp() = runTest {
        val r = connected()
        val evil = "hi #1@#r #cmd@erase #5@"
        r.driver.port(NotificationPort)!!.notify(GlassesNotification(1, "org.x", evil, evil, evil, Instant.fromEpochSeconds(9), evil))
        r.driver.text(evil)
        r.driver.port(TextPort)!!.clear()
        r.driver.port(QuickNotePort)!!.show(0, QuickNote(evil, evil))
        r.driver.port(TranscribePort)!!.run { open(); caption(evil, final = true); close() }
        val json = r.glasses.left.view.value.notifications.single()
        assertTrue("# 1@#r # cmd@erase" in json, json)
        assertEquals("hi # 1@#r # cmd@erase # 5@", r.glasses.right.view.value.notes[1]?.first)
    }

    @Test
    fun aNotificationGoesToTheLeftArmAndCanBeTakenBack() = runTest {
        val r = connected()
        val port = r.driver.port(NotificationPort)!!
        val n = GlassesNotification(1, "org.example", "Example", "Say \"hi\"", "a\nb\\c", Instant.fromEpochSeconds(5))
        assertEquals(PortResult.Ok, port.notify(n))
        assertEquals(PortResult.Ok, port.notify(n.copy(id = 2)))
        val json = r.glasses.left.view.value.notifications.first()
        assertTrue(""""title":"Say \"hi\""""" in json, json)
        assertTrue(""""message":"a b\\c"""" in json, json)
        assertTrue(""""date":"1970-01-01 00:00:05","display_name":"Example"""" in json, json)
        assertTrue(r.glasses.right.view.value.notifications.isEmpty())
        port.remove(1)
        port.remove(1)
        delay(1.seconds)
        val id = Regex(""""msg_id":(\d+)""").find(json)!!.groupValues[1].toLong()
        assertEquals(listOf(id), r.glasses.left.view.value.removed)
        assertEquals(PortResult.Ok, port.setDisplay(NotificationDisplay(autoDisplay = true, displaySeconds = 7)))
        assertEquals(listOf(1, 7), r.glasses.right.view.value.settings[G1Op.NOTIFICATION_DISPLAY])
    }

    @Test
    fun evenAiScrollsTheAnswerUntilATapThenLeaves() = runTest {
        val r = connected()
        val ai = r.driver.port(EvenAiPort)!!
        val requests = mutableListOf<EvenAiRequest>()
        backgroundScope.launch { ai.requests.collect { requests += it } }
        r.glasses.holdForAi()
        runCurrent()
        assertEquals(1, r.events.count { it is AiTrigger })
        r.glasses.releaseAi()
        runCurrent()
        assertEquals<List<EvenAiRequest>>(listOf(EvenAiRequest.SpeechEnded(timedOut = false)), requests)
        assertEquals(PortResult.Ok, ai.open())
        assertEquals(PortResult.Ok, ai.thinking())
        val ref = TurnRef(TurnId(1), 1)
        ai.reply(ref, List(3) { "a$it" }.joinToString("\n") + "\n", final = false)
        ai.reply(ref, List(4) { "b$it" }.joinToString("\n"), final = true)
        delay(1.seconds)
        assertEquals("a0\na1\na2\nb0\nb1\n", r.glasses.right.view.value.text)
        delay(5.seconds)
        assertEquals("a2\nb0\nb1\nb2\nb3\n", r.glasses.right.view.value.text)
        r.glasses.tap(Lens.Left)
        delay(1.seconds)
        assertEquals("a0\na1\na2\nb0\nb1\n", r.glasses.right.view.value.text)
        r.glasses.doubleTap()
        delay(1.seconds)
        assertTrue(EvenAiRequest.Closed in requests)
        assertEquals(PortResult.NotConnected, ai.reply(ref, "late", final = true))
    }

    @Test
    fun aFinishedAnswerClosesByItselfAndAMissingReleaseEndsTheQuestion() = runTest {
        val r = connected()
        val ai = r.driver.port(EvenAiPort)!!
        val requests = mutableListOf<EvenAiRequest>()
        backgroundScope.launch { ai.requests.collect { requests += it } }
        r.glasses.holdForAi()
        delay(34.seconds)
        assertEquals<List<EvenAiRequest>>(listOf(EvenAiRequest.SpeechEnded(timedOut = true)), requests)
        ai.reply(TurnRef(TurnId(1), 1), "Yes.", final = true)
        delay(5.seconds)
        assertEquals("Yes.\n\n", r.glasses.right.view.value.text)
        delay(6.seconds)
        assertEquals(0, r.glasses.right.view.value.screen)
        assertEquals(EvenAiRequest.Closed, requests.last())
    }

    @Test
    fun theMicrophoneRunsOnlyWhileSomeoneListensAndLostPacketsAreFilled() = runTest {
        val r = connected()
        // With a text up the glasses refuse to listen: it is taken away for a moment.
        r.driver.text("a brief")
        val chunks = async { r.driver.port(MicPort)!!.native.capture().take(2).toList() }
        r.glasses.right.view.first { it.mic }
        delay(1.seconds)
        assertEquals("a brief\n", r.glasses.right.view.value.text)
        r.glasses.right.audio(250)
        r.glasses.right.audio(252)
        val got = withTimeout(5.seconds) { chunks.await() }
        assertEquals(listOf(10, 20), got.map { it.samples.size / Lc3Params.FRAME_SAMPLES })
        withTimeout(5.seconds) { r.glasses.right.view.first { !it.mic } }
    }

    @Test
    fun settingsReachTheGlassesOnTheirOwnScales() = runTest {
        val r = connected()
        delay(3.seconds)
        val port = r.driver.port(SettingsPort)!!
        for (c in listOf(
            SettingChange.Brightness(100, auto = false), SettingChange.HeadUp(enabled = false, angle = 40), SettingChange.WearDetection(false),
            SettingChange.DisplayPosition(3, 5), SettingChange.DoubleTap(DoubleTapAction.Transcribe), SettingChange.Language("fr"),
        )) assertEquals(PortResult.Ok, port.apply(c), "$c")
        val set = r.glasses.right.view.value.settings
        assertEquals(listOf(42, 0), set[G1Op.BRIGHTNESS])
        assertEquals(listOf(40, 3), set[G1Op.HEAD_UP_ANGLE], "the second number stays as it was read")
        assertEquals(listOf(2), set[G1Op.HEAD_UP_ACTION])
        assertEquals(listOf(0, 3, 5), set[G1ArmSim.key(G1Op.SETTING, 2)])
        assertEquals(listOf(5), set[G1ArmSim.key(G1Op.SETTING, 5)])
        assertEquals(listOf(5), set[G1ArmSim.key(G1Op.LANGUAGE, 1)])
        assertEquals(PortResult.Unsupported, port.apply(SettingChange.Language("xx")))
        assertEquals(PortResult.Unsupported, port.apply(SettingChange.Shortcuts(emptyList())))
        assertEquals(PortResult.Ok, port.apply(SettingChange.SilentMode(true)))
        assertTrue(r.driver.port(TextPort)!!.show("hush") is PortResult.Rejected)
    }

    @Test
    fun aTapConfirmsTheLevelHeadPosition() = runTest {
        val r = connected()
        delay(3.seconds)
        val port = r.driver.port(SettingsPort)!!
        assertEquals(PortResult.Ok, port.apply(SettingChange.HeadLevel(HeadLevelStep.Start)))
        assertEquals(true, port.settings.value?.levelling)
        val seen = mutableListOf<List<Int>?>()
        backgroundScope.launch { r.glasses.right.view.collect { seen += it.settings[G1ArmSim.key(G1Op.HEAD_ZERO, 2)] } }
        r.glasses.tap(Lens.Right)
        delay(1.seconds)
        assertEquals(listOf<List<Int>?>(listOf(1, 0), listOf(1, 1), listOf(0, 0)), seen.distinct())
        assertEquals(false, port.settings.value?.levelling)
    }

    @Test
    fun aDoubleTapStartsTheChosenApp() = runTest {
        val r = connected()
        delay(3.seconds)
        val settings = r.driver.port(SettingsPort)!!
        val got = mutableListOf<Any>()
        backgroundScope.launch { r.driver.port(TranslatePort)!!.requests.collect { got += it } }
        backgroundScope.launch { r.driver.port(TeleprompterPort)!!.requests.collect { got += it } }
        for (a in listOf(DoubleTapAction.Translate, DoubleTapAction.Teleprompt, DoubleTapAction.Navigate)) {
            settings.apply(SettingChange.DoubleTap(a))
            r.glasses.doubleTap()
            delay(1.seconds)
        }
        assertEquals(listOf<Any>(TranslateRequest.Opened, TeleprompterRequest.ListScripts), got)
        assertEquals(listOf(1, 1), r.glasses.right.view.value.settings[G1Op.CANNOT_START], "a trip starts on the phone")
    }

    @Test
    fun theTeleprompterScrollsByTimeByTapAndAfterTheSpeaker() = runTest {
        val r = connected()
        val port = r.driver.port(TeleprompterPort)!!
        val script = List(12) { "line $it" }.joinToString("\n")
        fun shown() = r.glasses.right.view.value.text!!.lines().first()
        assertEquals(PortResult.Ok, port.start(TeleprompterStart(script, TeleprompterMode.Auto, 60, 3.seconds)))
        assertEquals("line 0", shown())
        delay(6.seconds)
        assertEquals("line 1", shown())
        r.glasses.tap(Lens.Right)
        delay(500.milliseconds)
        assertEquals("line 6", shown())
        assertEquals(PortResult.Ok, port.stop())
        assertEquals(0, r.glasses.left.view.value.screen)
        assertEquals(PortResult.Ok, port.start(TeleprompterStart(script, TeleprompterMode.Ai, 60, Duration.ZERO)))
        port.follow(script.indexOf("line 4") + 2)
        assertEquals("line 4", shown())
        val closed = async { port.requests.first { it == TeleprompterRequest.Closed } }
        r.glasses.doubleTap()
        withTimeout(5.seconds) { closed.await() }
        assertEquals(PortResult.NotConnected, port.follow(0))
    }

    @Test
    fun translateShowsBothTextsAndOpensTheMicrophoneFirst() = runTest {
        val r = connected()
        val port = r.driver.port(TranslatePort)!!
        assertEquals(PortResult.Ok, port.open(LanguagePair("en", "fr"), emptyList()))
        assertTrue(r.glasses.right.view.value.mic)
        port.result("Good morn", "", final = false)
        assertEquals("Good morn", r.glasses.right.view.value.heard)
        port.result("Good morning", "Bonjour", final = true)
        port.result("How are you", "Comment allez-vous", final = true)
        assertEquals("Good morning\rHow are you", r.glasses.left.view.value.heard)
        assertEquals("Bonjour\rComment allez-vous", r.glasses.left.view.value.text)
        assertEquals(PortResult.Ok, port.close())
        assertTrue(!r.glasses.right.view.value.mic)
        assertEquals(0, r.glasses.right.view.value.screen)
    }

    @Test
    fun transcribeKeepsTheLastFourLinesAndNoticesWhenItIsClosed() = runTest {
        val r = connected()
        val port = r.driver.port(TranscribePort)!!
        assertEquals(PortResult.Ok, port.open())
        for (i in 0..5) assertEquals(PortResult.Ok, port.caption("said $i", final = true))
        assertEquals(listOf("said 2", "said 3", "said 4", "said 5"), r.glasses.right.view.value.text!!.split("\n").filter { it.isNotEmpty() })
        val closed = async { port.requests.first { it == TranscribeRequest.Closed } }
        r.glasses.lookUp()
        withTimeout(10.seconds) { closed.await() }
        assertEquals(PortResult.NotConnected, port.caption("late", final = true))
    }

    @Test
    fun navigationNeedsBothMapsAndShowsTheTurn() = runTest {
        val r = connected()
        val port = r.driver.port(NavigationPort)!!
        assertEquals(PortResult.Ok, port.start())
        assertEquals(mapOf(2 to 4624, 3 to 16592), r.glasses.left.view.value.maps.mapValues { it.value.size })
        assertEquals(PortResult.Ok, port.guidance(Guidance(TurnSign.Right, "120 m", "Rue de l\u2019\u00c9glise", "5 min", "1.2 km", "12:30", "4 km/h")))
        assertEquals("3|5 min|1.2 km|Rue de l\u2019\u00c9glise|120 m|4 km/h|", r.glasses.right.view.value.text)
        val levels = ByteArray(136 * 136).also { it[0] = 15; it[1] = 5; it[8] = 1 }
        assertEquals(PortResult.Ok, port.miniMap(Gray4Image(136, 136, levels), 0))
        val planes = r.glasses.right.view.value.maps[2]!!
        assertEquals(listOf(3, 0, 1), listOf(planes[0].toInt(), planes[1].toInt(), planes[2312].toInt()))
        assertEquals(PortResult.Unsupported, port.miniMap(Gray4Image(136, 136, levels), 90))
        delay(20.seconds)
        val exited = async { port.requests.first { it == NavigationRequest.Exited } }
        r.glasses.doubleTap()
        withTimeout(5.seconds) { exited.await() }
    }

    @Test
    fun theDashboardTakesTheChosenPaneAndLocalTime() = runTest {
        val r = connected()
        val port = r.driver.port(DashboardPort)!!
        assertEquals(PortResult.Ok, port.configure(DashboardLook(DashboardLayout.Full, DashboardPane.Stocks, twelveHours = true)))
        assertEquals(PortResult.Ok, port.push(listOf(DashboardWidget.Weather(-3.4, "Snow"))))
        val now = Instant.fromEpochSeconds(1_700_000_000)
        val events = List(8) { CalendarItem("Meeting $it with a long title", now, now + 30.minutes, "Room $it") }
        assertEquals(PortResult.Ok, port.push(listOf(DashboardWidget.Calendar(events))))
        assertEquals(PortResult.Ok, port.push(listOf(DashboardWidget.Stocks(listOf(StockQuote("ACME", 110.0, 10.0))))))
        // Not on the chosen pane: nothing to send.
        assertEquals(PortResult.Ok, port.push(listOf(DashboardWidget.News(listOf(Headline("t", "s"))))))
        val d = r.glasses.left.view.value.dashboard
        assertEquals(listOf<Byte>(0, 1), d[6]!!.last().toList())
        assertEquals(listOf<Byte>(9, -3, 0, 1, 2), d[1]!!.last().takeLast(5))
        val calendar = d[3]!!.last().decodeToString()
        assertTrue("10:13-10:43" in calendar && "Meeting 7" in calendar, calendar)
        assertEquals(4, d[4]!!.size)
        assertTrue("ACME" in d[4]!!.first().decodeToString() && "+10.00%" in d[4]!!.first().decodeToString())
        assertEquals(listOf<Byte>(0, 1, 2, 2, 2), d[4]!![1].toList())
        assertNull(d[5])
        assertEquals(PortResult.Ok, r.driver.port(TranscribePort)!!.open())
        assertTrue(port.push(listOf(DashboardWidget.Calendar(emptyList()))) is PortResult.Rejected)
    }

    @Test
    fun quickNotesAreShownAndRecordingsFetchedAndDeleted() = runTest {
        val r = connected()
        val port = r.driver.port(QuickNotePort)!!
        assertEquals(PortResult.Ok, port.show(2, QuickNote("Shopping", "milk, ".repeat(60))))
        val (title, body) = r.glasses.left.view.value.notes[3]!!
        assertEquals("Shopping", title)
        assertEquals(255, body.length)
        assertEquals(PortResult.Ok, port.show(2, null))
        assertEquals("" to "", r.glasses.left.view.value.notes[3])

        val announced = async { port.recordings.first() }
        runCurrent()
        r.glasses.right.record(2, ByteArray(2000) { it.toByte() })
        assertEquals(announced.await(), port.list())
        val rec = port.list()!!.single()
        assertEquals(2, rec.id)
        assertEquals(100, port.fetch(rec)!!.samples.size / Lc3Params.FRAME_SAMPLES)
        assertNull(port.fetch(rec.copy(key = rec.key + 1)), "audio that does not match its checksum")
        r.glasses.right.record(3, ByteArray(20))
        assertEquals(PortResult.Ok, port.delete(rec))
        assertEquals(setOf(3), r.glasses.right.recordings.keys.toSet())
    }

    @Test
    fun aDictatedNoteGrowsOnTheLens() = runTest {
        val r = connected()
        val port = r.driver.port(QuickNotePort)!!
        assertEquals(PortResult.Ok, port.startDictation())
        assertEquals(PortResult.Ok, port.dictated("buy milk", final = false))
        assertEquals("buy milk", r.glasses.right.view.value.text)
        assertEquals(PortResult.Ok, port.stopDictation())
        assertEquals(0, r.glasses.right.view.value.screen)
    }

    private companion object {
        val COUNTING = Lc3DecoderFactory {
            object : Lc3Decoder {
                override fun decode(frame: ByteArray?, offset: Int, length: Int) = ShortArray(Lc3Params.FRAME_SAMPLES)
                override fun close() = Unit
            }
        }

        object QuietLog : UnknownLog {
            override suspend fun record(frame: UnknownFrame) = Unit
        }

        fun paired(g: G1Sim, model: GlassesModel = GlassesModel.G1) = object : PairingStore {
            override suspend fun load() =
                Pairing(model, mapOf(Lens.Left to g.left.addr, Lens.Right to g.right.addr), null, Instant.fromEpochSeconds(0))
            override suspend fun save(pairing: Pairing) = Unit
            override suspend fun clear() = Unit
        }
    }
}
