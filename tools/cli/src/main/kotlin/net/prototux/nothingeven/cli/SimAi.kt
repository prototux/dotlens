package net.prototux.nothingeven.cli

import java.time.ZoneId
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import net.prototux.nothingeven.core.data.config.AppConfig
import net.prototux.nothingeven.core.data.config.EndpointConfig
import net.prototux.nothingeven.core.data.db.JvmDatabase
import net.prototux.nothingeven.core.device.GlassesModel
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.Pairing
import net.prototux.nothingeven.core.device.PairingStore
import net.prototux.nothingeven.core.device.UnknownFrame
import net.prototux.nothingeven.core.device.UnknownLog
import net.prototux.nothingeven.core.device.audio.AudioIn
import net.prototux.nothingeven.core.device.audio.Pcm16k
import net.prototux.nothingeven.core.features.FeatureHost
import net.prototux.nothingeven.core.features.FeatureRegistry
import net.prototux.nothingeven.core.features.FeatureState
import net.prototux.nothingeven.core.features.evenai.EvenAiDeps
import net.prototux.nothingeven.core.features.evenai.EvenAiFeature
import net.prototux.nothingeven.core.features.evenai.history.DbHistoryStore
import net.prototux.nothingeven.core.link.LinkState
import net.prototux.nothingeven.core.link.MonotonicClock
import net.prototux.nothingeven.core.providers.ProviderSet
import net.prototux.nothingeven.core.providers.builtinProviders
import net.prototux.nothingeven.core.sim.GlassesSim
import net.prototux.nothingeven.core.sim.SimWorld
import net.prototux.nothingeven.core.sim.evenai.EvenAiSim
import net.prototux.nothingeven.core.sim.evenai.PopupState
import net.prototux.nothingeven.core.sim.evenai.SimHistoryItem
import net.prototux.nothingeven.device.g2.G2Driver
import net.prototux.nothingeven.device.g2.G2DriverConfig
import net.prototux.nothingeven.ui.graph.live.AssistantProviders
import net.prototux.nothingeven.ui.graph.live.ProviderBuilder
import net.prototux.nothingeven.ui.graph.live.SettingsFeatureConfig

/**
 * `ne sim-ai`: Even AI end to end on the simulated G2, in real time. A long press opens the popup, a fake
 * microphone speaks, the real OpenAI-compatible STT and LLM providers talk to local fake servers ([FakeAiServers]),
 * the model calls `g2_brightness` (one skill card), the answer streams onto the glasses in paced REPLY packets,
 * the history page lists the turn from the database, and the popup is closed. Exit code 0 when every step held.
 */
class SimAi(private val verbose: Boolean) {
    private val start = TimeSource.Monotonic.markNow()
    private var failures = 0

    fun run(): Int = runBlocking {
        val simScope = CoroutineScope(coroutineContext + Job(coroutineContext[Job]))
        val world = SimWorld(simScope)
        val glasses = GlassesSim(world)
        val driver = G2Driver(world.central(), pairing(glasses), QuietUnknownLog(), driverConfig())
        val db = JvmDatabase.open(null)
        val servers = FakeAiServers(::log)
        val config = MutableStateFlow(
            AppConfig(llm = EndpointConfig(FakeAiServers.LLM_URL, "sim-llm"), stt = EndpointConfig(FakeAiServers.STT_URL, "sim-stt")),
        )
        val builder = ProviderBuilder(builtinProviders(), NoSecrets, servers)
        val providers = AssistantProviders(config, builder, simScope, ::log)
        val feature = EvenAiFeature(EvenAiDeps(history = DbHistoryStore(db.history), audioIn = SpeakingMic(), services = { providers.services() }))
        val host = FeatureHost(driver, FeatureRegistry(listOf(feature)), ProviderSet.Empty, SettingsFeatureConfig(config), log = ::log)
        val link = launch { driver.run() }
        val features = launch { host.run() }
        val ai = glasses.evenAi

        check("connect and init") { driver.status.first { s -> Lens.entries.all { s.links[it] == LinkState.Ready } } }
        check("Even AI running, home screen pushed") {
            host.states.first { it[EvenAiFeature.ID] == FeatureState.Running }
            ai.view.first { it.home != null }
        }
        ai.view.value.home?.let { h -> say("   home: \"${h.greeting}\", ${h.suggestions.size} suggestion(s)") }
        check("long press opens the popup") {
            ai.wake(EvenAiSim.SOURCE_LONG_PRESS)
            ai.view.first { it.state != PopupState.Closed }
        }
        check("speech heard and transcribed") { ai.view.first { it.question == FakeAiServers.QUESTION } }
        check("skill card shown (g2_brightness)") { ai.view.first { it.card != null } }
        ai.view.value.card?.let { say("   card: ${it.kind} \"${it.title}\" value ${it.value}") }
        check("answer streamed and finished") { ai.view.first { it.answerDone && it.answer.isNotEmpty() } }
        reportPacing(ai)
        check("brightness applied on the glasses") { glasses.view.first { it.settings.brightness == FakeAiServers.LEVEL } }
        check("history page lists the turn") {
            delay(500.milliseconds) // the turn is saved after the last REPLY
            ai.requestHistory(requestId = 1)
            // Topic titles are cut on the wire, so the question starts with the title.
            ai.view.first { v -> v.history.any { p -> p.items.any { it is SimHistoryItem.Topic && it.title.isNotEmpty() && FakeAiServers.QUESTION.startsWith(it.title) } } }
        }
        ai.view.value.history.lastOrNull()?.items?.forEach { say("   history: $it") }
        val store = DbHistoryStore(db.history)
        store.sessions(limit = 1).firstOrNull()?.let { s ->
            store.turns(s.id).forEach { t -> say("   saved turn ${t.id}: ${t.answer.length} chars answered (the model sent ${FakeAiServers.ANSWER.length})") }
        }
        check("exit closes the popup") {
            ai.close()
            ai.view.first { it.state == PopupState.Closed }
        }
        say("   server calls: ${servers.calls.joinToString()}")
        if (ai.view.value.problems.isNotEmpty()) {
            failures++
            say("== problems the simulated firmware saw: ${ai.view.value.problems}")
        }

        features.cancelAndJoin()
        link.cancelAndJoin()
        simScope.cancel()
        builder.close()
        db.close()
        println(if (failures == 0) "\nsim-ai: OK" else "\nsim-ai: $failures step(s) failed")
        if (failures == 0) 0 else 1
    }

    /** PROTOCOL_NATIVE.md §1.6 limits: REPLY packets of at most 512 B text, at least 150 ms apart (v1). */
    private fun reportPacing(ai: EvenAiSim) {
        val v = ai.view.value
        say("   answer: ${v.answer.length} chars in ${v.replyPackets} REPLY packet(s), largest ${v.largestReply} B, shortest gap ${v.shortestReplyGapMs} ms")
        val sizeOk = v.largestReply <= 512
        val gapOk = (v.shortestReplyGapMs ?: Long.MAX_VALUE) >= 150
        if (!sizeOk || !gapOk || v.replyPackets < 2) failures++
        say("== pacing (<= 512 B, >= 150 ms, several packets): ${if (sizeOk && gapOk && v.replyPackets >= 2) "ok" else "FAILED"}")
    }

    private suspend fun check(name: String, wait: suspend () -> Any) {
        val ok = withTimeoutOrNull(STEP_TIMEOUT) { wait() } != null
        if (!ok) failures++
        say("== $name: ${if (ok) "ok" else "FAILED"}")
    }

    /** Half a second of quiet, a loud second of "speech", then silence: what the energy gate expects. */
    private class SpeakingMic : AudioIn {
        override val name = "fake microphone"

        override fun capture(): Flow<Pcm16k> = flow {
            var n = 0
            while (true) {
                delay(100.milliseconds)
                val level: Short = if (n++ in 5 until 15) 8_000 else 0
                emit(Pcm16k(ShortArray(1_600) { if (it % 2 == 0) level else (-level).toShort() }))
            }
        }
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
        val STEP_TIMEOUT = 20.seconds
    }
}
