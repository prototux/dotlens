package net.prototux.nothingeven.cli

import java.time.ZoneId
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import net.prototux.nothingeven.core.data.config.AppConfig
import net.prototux.nothingeven.core.data.config.NavigationConfig
import net.prototux.nothingeven.core.data.config.TranscribeConfig
import net.prototux.nothingeven.core.data.config.conversate.ConversateConfig
import net.prototux.nothingeven.core.data.db.AppDatabase
import net.prototux.nothingeven.core.data.db.JvmDatabase
import net.prototux.nothingeven.core.data.db.conversate.KbKind
import net.prototux.nothingeven.core.device.GlassesModel
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.Pairing
import net.prototux.nothingeven.core.device.PairingStore
import net.prototux.nothingeven.core.device.TeleprompterMode
import net.prototux.nothingeven.core.device.UnknownFrame
import net.prototux.nothingeven.core.device.UnknownLog
import net.prototux.nothingeven.core.device.navigate.TurnSign
import net.prototux.nothingeven.core.features.Feature
import net.prototux.nothingeven.core.features.FeatureHost
import net.prototux.nothingeven.core.features.FeatureRegistry
import net.prototux.nothingeven.core.features.FeatureState
import net.prototux.nothingeven.core.features.conversate.ConversateDeps
import net.prototux.nothingeven.core.features.conversate.ConversateFeature
import net.prototux.nothingeven.core.features.conversate.ConversateServices
import net.prototux.nothingeven.core.features.conversate.DbKnowledge
import net.prototux.nothingeven.core.features.conversate.DbSessionStore
import net.prototux.nothingeven.core.features.navigate.NavUpdate
import net.prototux.nothingeven.core.features.navigate.NavigateDeps
import net.prototux.nothingeven.core.features.navigate.NavigateFeature
import net.prototux.nothingeven.core.features.notes.NotesDeps
import net.prototux.nothingeven.core.features.notes.NotesFeature
import net.prototux.nothingeven.core.features.quicklist.QuickListDeps
import net.prototux.nothingeven.core.features.quicklist.QuickListFeature
import net.prototux.nothingeven.core.features.teleprompt.DbScriptLibrary
import net.prototux.nothingeven.core.features.teleprompt.TeleprompterDeps
import net.prototux.nothingeven.core.features.teleprompt.TeleprompterFeature
import net.prototux.nothingeven.core.features.terminal.TerminalDeps
import net.prototux.nothingeven.core.features.terminal.TerminalFeature
import net.prototux.nothingeven.core.features.transcribe.TranscribeDeps
import net.prototux.nothingeven.core.features.transcribe.TranscribeFeature
import net.prototux.nothingeven.core.features.translate.TranslateDeps
import net.prototux.nothingeven.core.features.translate.TranslateFeature
import net.prototux.nothingeven.core.link.LinkState
import net.prototux.nothingeven.core.link.MonotonicClock
import net.prototux.nothingeven.core.providers.ProviderSet
import net.prototux.nothingeven.core.providers.nav.GeocoderProvider
import net.prototux.nothingeven.core.providers.nav.MapTileProvider
import net.prototux.nothingeven.core.providers.nav.RouterProvider
import net.prototux.nothingeven.core.providers.notes.LocalNotes
import net.prototux.nothingeven.core.providers.tasks.LocalTasks
import net.prototux.nothingeven.core.providers.terminal.PermissionOption
import net.prototux.nothingeven.core.providers.terminal.Phase
import net.prototux.nothingeven.core.providers.terminal.StreamItem
import net.prototux.nothingeven.core.providers.terminal.TerminalEvent
import net.prototux.nothingeven.core.sim.GlassesSim
import net.prototux.nothingeven.core.sim.SimWorld
import net.prototux.nothingeven.device.g2.G2Driver
import net.prototux.nothingeven.device.g2.G2DriverConfig
import net.prototux.nothingeven.ui.graph.live.SettingsFeatureConfig

/**
 * `ne sim-apps`: the P5 native apps on the simulated G2, in real time, each through the real driver and feature
 * with stand-in servers ([SimAppsFakes.kt]): Conversate (rules plus a fake Laya), Translate, Transcribe into a
 * note, Teleprompt following the voice, Navigate on our own route with a map frame then handed to an OsmAnd-like
 * app, a QuickList tick going back to the list, a dictated note, and a Terminal permission request answered on
 * the glasses. Prints what the simulated glasses show; exit code 0 when every step held.
 */
class SimApps(private val verbose: Boolean) {
    private val start = TimeSource.Monotonic.markNow()
    private var failures = 0

    private val laya = FakeLaya()
    private val osmAnd = FakeOsmAnd()
    private val terminalServer = FakeTerminal()
    private val tiles = StripeTiles()

    private val config = MutableStateFlow(
        AppConfig(
            // Cues as soon as the rules allow, so two sentences are enough.
            conversate = ConversateConfig(decisionModel = "laya", minIntervalS = 0.0, refractoryS = 0.0, minWords = 4, minCharsSinceLast = 10),
            transcribe = TranscribeConfig(saveToNotes = true),
            navigation = NavigationConfig(
                locationSource = "simulate", fixedLat = DemoRoute.A.lat, fixedLon = DemoRoute.A.lon, simulateSpeedMps = 30.0,
                favorites = listOf("Office=${DemoRoute.C.lat},${DemoRoute.C.lon}"),
            ),
        ),
    )

    fun run(): Int = runBlocking {
        val simScope = CoroutineScope(coroutineContext + Job(coroutineContext[Job]))
        val world = SimWorld(simScope)
        val glasses = GlassesSim(world)
        val driver = G2Driver(world.central(), pairing(glasses), QuietUnknownLog(), driverConfig())
        val db = JvmDatabase.open(null)
        seed(db)
        val apps = features(db)
        val providers = ProviderSet.Builder().add(RouterProvider, DemoRouter()).add(GeocoderProvider, DemoGeocoder()).add(MapTileProvider, tiles).build()
        val host = FeatureHost(driver, FeatureRegistry(apps.all), providers, SettingsFeatureConfig(config), log = ::log)
        val link = launch { driver.run() }
        val running = launch { host.run() }

        check("connect and init") { driver.status.first { s -> Lens.entries.all { s.links[it] == LinkState.Ready } } }
        check("all eight apps running") { host.states.first { states -> apps.all.all { states[it.id] == FeatureState.Running } } }
        conversate(glasses)
        translate(glasses)
        transcribe(glasses, db)
        teleprompt(glasses, apps.teleprompter, db)
        navigate(glasses, apps.navigate)
        quickList(glasses, db)
        notes(glasses, db)
        terminal(glasses)

        running.cancelAndJoin()
        link.cancelAndJoin()
        simScope.cancel()
        db.close()
        println(if (failures == 0) "\nsim-apps: OK" else "\nsim-apps: $failures step(s) failed")
        if (failures == 0) 0 else 1
    }

    private class Apps(val teleprompter: TeleprompterFeature, val navigate: NavigateFeature, val all: List<Feature>)

    private fun features(db: AppDatabase): Apps {
        val quickList = QuickListFeature(QuickListDeps { LocalTasks(db.quickList) })
        val notes = NotesFeature(NotesDeps({ LocalNotes(db.notes) }, Talker(1), stt = { ScriptedStt("Call the plumber on Monday") }))
        val conversate = ConversateFeature(
            ConversateDeps(
                services = { ConversateServices(stt = ScriptedStt(*CONVERSATION), llm = ConversateLlm(), decision = listOf(laya)) },
                phoneMic = Talker(CONVERSATION.size),
                store = DbSessionStore(db.conversate),
                knowledge = DbKnowledge(db.knowledge),
                quickList = quickList,
            ),
        )
        val translate = TranslateFeature(TranslateDeps(Talker(2), { ScriptedStt("where is the station", "thank you very much") }) { FakeTranslator() })
        val transcribe = TranscribeFeature(TranscribeDeps(Talker(2), { ScriptedStt("first item is the budget", "second item is hiring") }, notes))
        val teleprompter = TeleprompterFeature(TeleprompterDeps(DbScriptLibrary(db.scripts), Talker(2)) { ScriptedStt(*SPOKEN) })
        val navigate = NavigateFeature(NavigateDeps(handoff = listOf(osmAnd)))
        val terminal = TerminalFeature(TerminalDeps(server = { terminalServer }))
        return Apps(teleprompter, navigate, listOf(conversate, translate, transcribe, teleprompter, navigate, quickList, notes, terminal))
    }

    private suspend fun seed(db: AppDatabase) {
        val now = Clock.System.now()
        db.knowledge.add(KbKind.PrepNote, "Vendor call", "Ask who presents the Q3 plan.", now)
        db.scripts.add("Keynote", SCRIPT, now)
        db.quickList.add("Milk", now)
        db.quickList.add("Eggs", now)
    }

    private suspend fun conversate(glasses: GlassesSim) {
        val cv = glasses.conversate
        say("-- Conversate (rules + Laya)")
        check("the glasses' menu lists the prep notes") {
            cv.openFromMenu()
            cv.view.first { it.notes.isNotEmpty() }
        }
        say("   notes: ${cv.view.value.notes.map { it.second }}")
        check("captions and a cue card") {
            cv.selectNote(cv.view.value.notes.first().first)
            cv.view.first { it.cue != null && it.lines.size >= 2 }
        }
        cv.view.value.lines.forEach { say("   caption: $it") }
        cv.view.value.cue?.let { say("   cue card: \"${it.title}\" - ${it.text}") }
        say("   Laya decided ${laya.calls.size} window(s)")
        check("the end shows the closing card") {
            cv.endSession()
            cv.view.first { v -> v.cues.any { it.text.startsWith("Marek presents") } }
        }
        say("   closing: ${cv.view.value.cues.last().text}")
        problems("conversate", cv.view.value.problems)
    }

    private suspend fun translate(glasses: GlassesSim) {
        val t = glasses.translate
        say("-- Translate")
        check("two lines heard and translated") {
            t.open()
            t.view.first { v -> v.lines.count { it.final } >= 2 }
        }
        say("   pair ${t.view.value.srcKey} -> ${t.view.value.dstKey}")
        t.view.value.lines.filter { it.final }.forEach { say("   \"${it.source}\" -> \"${it.translation}\"") }
        t.close()
    }

    private suspend fun transcribe(glasses: GlassesSim, db: AppDatabase) {
        val t = glasses.transcribe
        say("-- Transcribe -> note")
        check("captions on the glasses") {
            t.open()
            t.view.first { it.lines.size >= 2 }
        }
        t.view.value.lines.forEach { say("   caption: $it") }
        check("closing saves the transcript as a note") {
            t.close()
            waitFor { db.notes.all().any { "budget" in it.body } }
        }
        db.notes.all().lastOrNull()?.let { say("   note \"${it.title}\": ${it.body.replace('\n', ' ')}") }
    }

    private suspend fun teleprompt(glasses: GlassesSim, feature: TeleprompterFeature, db: AppDatabase) {
        val tp = glasses.teleprompter
        say("-- Teleprompt (AI follow)")
        val script = db.scripts.recentOnce(1).single()
        check("the script follows the voice") {
            feature.start(script.id, TeleprompterMode.Ai)
            tp.view.first { it.aiSyncs >= 2 }
        }
        val v = tp.view.value
        say("   ${v.pages.size} page(s) sent, ${v.aiSyncs} voice sync(s); top line now ${v.position}: \"${v.visible.firstOrNull()}\"")
        feature.stop()
        problems("teleprompt", v.problems)
    }

    private suspend fun navigate(glasses: GlassesSim, feature: NavigateFeature) {
        val nav = glasses.navigate
        say("-- Navigate (own route, then OsmAnd)")
        check("the favourites are offered") {
            nav.openFromMenu()
            nav.view.first { it.destinations.isNotEmpty() }
        }
        say("   destinations: ${nav.view.value.destinations}")
        check("turn by turn with a mini map, then arrival") {
            nav.pick(0)
            nav.view.first { it.guidance != null && it.miniMap != null }
            nav.view.value.guidance?.let { say("   guidance: sign ${it.sign}, ${it.distance}, \"${it.road}\", ${it.remainingDistance} left") }
            nav.view.value.miniMap?.let { say("   mini map: ${it.width}x${it.height}, ${it.bitsPerPixel} bpp, ${it.bytes} B in ${it.fragments} fragment(s); ${tiles.fetched} tile(s) fetched") }
            nav.view.first { it.arrived }
        }
        say("   ${nav.view.value.guidanceFrames} guidance frame(s), arrived")
        config.value = config.value.let { it.copy(navigation = it.navigation.copy(app = "osmand")) }
        delay(1.seconds) // the feature restarts with the new settings
        check("a trip handed to OsmAnd mirrors its guidance") {
            feature.navigateTo("Rue B")
            waitFor { osmAnd.asked.isNotEmpty() }
            osmAnd.report(NavUpdate.Step(TurnSign.Left, 240.0, ""))
            nav.view.first { it.guidance?.distance == "240 m" }
        }
        say("   OsmAnd asked for ${osmAnd.asked.single().name}; glasses: sign ${nav.view.value.guidance?.sign}, ${nav.view.value.guidance?.distance}")
        osmAnd.report(NavUpdate.Ended)
        problems("navigate", nav.view.value.errors)
    }

    private suspend fun quickList(glasses: GlassesSim, db: AppDatabase) {
        val q = glasses.quickList
        say("-- QuickList")
        check("the list is on the glasses") { q.view.first { v -> v.rows.map { it.title }.containsAll(listOf("Milk", "Eggs")) } }
        q.view.value.rows.forEach { say("   [${if (it.done) "x" else " "}] ${it.title}") }
        check("a tick on the glasses reaches the list") {
            q.tick(q.view.value.rows.first { it.title == "Milk" }.uid)
            waitFor { db.quickList.all().any { it.title == "Milk" && it.done } }
        }
        problems("quicklist", q.view.value.problems)
    }

    private suspend fun notes(glasses: GlassesSim, db: AppDatabase) {
        val n = glasses.notes
        say("-- Notes (voice draft)")
        check("dictation streams into the draft") {
            n.open()
            n.newDraft()
            n.startVoice()
            n.view.first { it.draft.isNotEmpty() }
            delay(2.5.seconds)
            n.stopVoice()
            n.view.first { it.draftFinal }
        }
        say("   draft: \"${n.view.value.draft}\"")
        check("saving makes it a note") {
            n.saveDraft()
            waitFor { db.notes.all().any { it.body == n.view.value.draft } }
        }
        problems("notes", n.view.value.problems)
    }

    private suspend fun terminal(glasses: GlassesSim) {
        val app = glasses.terminal
        say("-- Terminal (even-terminal)")
        check("the session list") {
            app.start()
            app.view.first { it.sessions.isNotEmpty() }
        }
        say("   sessions: ${app.view.value.sessions.map { it.title }}")
        check("the agent's permission request on the glasses") {
            app.switchTo(app.view.value.sessions.single().id)
            delay(1.seconds)
            listOf(
                TerminalEvent.UserPrompt("clean up"),
                TerminalEvent.Status(Phase.TextStart),
                TerminalEvent.TextDelta("Removing build/."),
                TerminalEvent.Status(Phase.TextEnd),
                TerminalEvent.PermissionRequest("Bash", "rm -rf build", "", "tu", listOf(PermissionOption("Allow", "allow"), PermissionOption("Deny", "deny"))),
            ).forEachIndexed { i, e -> terminalServer.events.emit(StreamItem.Event(i + 1L, e)) }
            app.view.first { it.query != null }
        }
        app.view.value.texts().forEach { say("   screen: $it") }
        say("   query: ${app.view.value.query?.question} ${app.view.value.query?.options?.map { it.second }}")
        check("answered from the glasses") {
            app.answer(0)
            waitFor { "permission allow" in terminalServer.calls }
        }
        problems("terminal", app.view.value.problems)
    }

    private fun problems(app: String, problems: List<String>) {
        if (problems.isEmpty()) return
        failures++
        say("== problems the simulated $app app saw: $problems")
    }

    private suspend fun waitFor(condition: suspend () -> Boolean) {
        while (!condition()) delay(100)
    }

    private suspend fun check(name: String, wait: suspend () -> Any) {
        val ok = withTimeoutOrNull(STEP_TIMEOUT) { wait() } != null
        if (!ok) failures++
        say("== $name: ${if (ok) "ok" else "FAILED"}")
    }

    private fun driverConfig() = G2DriverConfig(
        utcOffset = { at -> ZoneId.systemDefault().rules.getOffset(java.time.Instant.ofEpochSecond(at.epochSeconds)).totalSeconds.seconds },
        engineClock = MonotonicClock(),
        log = ::log,
    )

    private fun log(line: String) {
        if (verbose) say("  $line")
    }

    private fun say(line: String) = println("[%7.3f s] %s".format(start.elapsedNow().inWholeMilliseconds / 1000.0, line))

    private fun pairing(glasses: GlassesSim) = object : PairingStore {
        private val p = Pairing(GlassesModel.G2, mapOf(Lens.Left to glasses.left.addr, Lens.Right to glasses.right.addr), pairedAt = Clock.System.now())

        override suspend fun load(): Pairing = p
        override suspend fun save(pairing: Pairing) = Unit
        override suspend fun clear() = Unit
    }

    private inner class QuietUnknownLog : UnknownLog {
        override suspend fun record(frame: UnknownFrame) {
            if (verbose) say("  unknown frame: $frame")
        }
    }

    private companion object {
        val STEP_TIMEOUT = 25.seconds

        val CONVERSATION = arrayOf(
            "so which one of you is going to present the Q3 plan?",
            "I think Marek volunteered last time and he knows the numbers",
        )
        const val SCRIPT = "Good morning everyone. Today we talk about the glasses, and how they follow your voice."
        val SPOKEN = arrayOf("good morning everyone today we talk", "about the glasses and how they follow")
    }
}
