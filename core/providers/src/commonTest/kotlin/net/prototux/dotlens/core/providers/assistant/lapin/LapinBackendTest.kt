package net.prototux.nothingeven.core.providers.assistant.lapin

import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import net.prototux.nothingeven.core.data.SecretStore
import net.prototux.nothingeven.core.data.SecretStoreUnavailableException
import net.prototux.nothingeven.core.device.AiTrigger
import net.prototux.nothingeven.core.providers.ProviderError
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.assistant.AssistantEvent
import net.prototux.nothingeven.core.providers.assistant.AssistantStatus
import net.prototux.nothingeven.core.providers.assistant.DeviceTool
import net.prototux.nothingeven.core.providers.assistant.DeviceTools
import net.prototux.nothingeven.core.device.audio.Pcm16k
import net.prototux.nothingeven.core.providers.audio.leBytes
import net.prototux.nothingeven.core.providers.audio.pcm16kOfLe
import net.prototux.nothingeven.core.providers.llm.ToolSpec
import net.prototux.nothingeven.core.providers.settings.SchemaResult
import net.prototux.nothingeven.core.providers.settings.SettingValue
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class LapinBackendTest {
    private val trigger = AiTrigger(AiTrigger.Kind.LongPress)

    private fun tools(slow: Boolean = false) = object : DeviceTools {
        override val tools = listOf(
            DeviceTool(ToolSpec("g2_battery", "Battery of the glasses", buildJsonObject { put("type", "object") })),
            DeviceTool(ToolSpec("g2_silent", "Do not disturb", buildJsonObject { put("type", "object") }), confirm = true, silent = true),
        )

        override suspend fun call(name: String, args: JsonObject): JsonObject {
            if (slow) delay(60_000)
            if (name == "g2_silent") error("glasses not connected")
            return buildJsonObject { put("battery", 80) }
        }
    }

    @Test
    fun helloCarriesIdentityCapabilitiesAndTheOfferedTools() = runTest {
        val h = LapinHarness(this, LapinConfig("ws://lapin.lan/v1/device", owner = " Jason ", playReplies = true, onlyTools = listOf("g2_battery")))
        h.start(tools())
        val hello = h.servers.receive().nextJson()
        assertEquals("hello", hello.type)
        assertEquals(1, hello["protocol"]!!.jsonPrimitive.int)
        assertEquals("glasses-test", hello["device_id"]!!.jsonPrimitive.content)
        assertEquals("token-test", hello["token"]!!.jsonPrimitive.content)
        assertEquals("jason", hello["owner"]!!.jsonPrimitive.content)
        val caps = hello["capabilities"]!!.jsonObject
        assertEquals(16_000, caps["audio_in"]!!.jsonObject["rate"]!!.jsonPrimitive.int)
        assertTrue("audio_out" in caps)
        val offered = hello["tools"]!!.jsonArray.map { it.jsonObject["name"]!!.jsonPrimitive.content }
        assertEquals(listOf("g2_battery"), offered)
    }

    @Test
    fun pendingWaitsForApprovalThenGoesOnline() = runTest {
        val h = LapinHarness(this)
        h.start()
        val server = h.servers.receive()
        server.nextJson()
        server.say("""{"type":"pending","message":"approve me"}""")
        assertEquals(AssistantStatus.Pending("glasses-test", "approve me"), h.backend.status.first { it is AssistantStatus.Pending })
        server.say("""{"type":"welcome","server":"lapin"}""")
        assertEquals(AssistantStatus.Online("lapin"), h.backend.status.first { it is AssistantStatus.Online })
    }

    @Test
    fun aRefusalIsShownAndRetriedOnlyAfterTheLongestBackOff() = runTest {
        val h = LapinHarness(this)
        h.start()
        val server = h.servers.receive()
        server.nextJson()
        server.say("""{"type":"error","message":"unauthorized"}""")
        assertEquals(AssistantStatus.Refused("unauthorized"), h.backend.status.first { it is AssistantStatus.Refused })
        val refusedAt = currentTime
        h.servers.receive()
        assertTrue(currentTime - refusedAt >= 10_000, "retried after ${currentTime - refusedAt} ms")
        assertIs<AssistantStatus.Refused>(h.backend.status.value, "the refusal stays visible while retrying")
    }

    @Test
    fun anUnreachableServerIsRetriedWithGrowingDelays() = runTest {
        val h = LapinHarness(this, reachable = { false })
        h.start()
        delay(30_000)
        // Delays of 1, 2, 5, 10, 10 s (each plus up to 25 % jitter): five or six attempts in 30 s.
        assertTrue(h.opens in 4..6, "opens=${h.opens}")
        assertIs<AssistantStatus.Offline>(h.backend.status.value)
    }

    @Test
    fun aVoiceTurnStreamsTheMicUntilEotAndEndsWithAFollowUp() = runTest {
        val h = LapinHarness(this, LapinConfig("ws://lapin.lan/v1/device", playReplies = true))
        h.start()
        val server = h.online()
        val mic = Channel<Pcm16k>(Channel.UNLIMITED)
        val (events, _) = h.collect(h.backend.session(trigger, mic.receiveAsFlow()))

        val wake = server.nextJson()
        assertEquals("wake", wake.type)
        assertEquals(1, wake["wake_id"]!!.jsonPrimitive.int)
        assertEquals("button", wake["source"]!!.jsonPrimitive.content)
        assertEquals(AssistantEvent.Listening, events.receive())

        // The mic goes up in 20 ms frames (320 samples), whatever size it arrives in.
        val frame = Pcm16k(ShortArray(LapinProtocol.MIC_FRAME_SAMPLES) { it.toShort() })
        mic.send(Pcm16k(frame.samples.copyOfRange(0, 100)))
        mic.send(Pcm16k(frame.samples.copyOfRange(100, 320)))
        assertContentEquals(byteArrayOf(LapinProtocol.AUDIO_UP) + frame.leBytes(), server.nextBinary())

        server.say("""{"type":"eot","wake_id":1}""")
        assertEquals(AssistantEvent.Thinking, events.receive())
        server.say("""{"type":"transcript","text":"what time is it","final":true}""")
        assertEquals(AssistantEvent.Question("what time is it", final = true), events.receive())
        mic.send(pcm16kOfLe(byteArrayOf(9, 9)))

        server.say("""{"type":"stream_open","kind":"tts","rate":22050,"channels":1}""")
        server.sayAudio(7, byteArrayOf(5, 6))
        server.say("""{"type":"stream_close"}""")
        server.say("""{"type":"reply","text":"Ten past nine. Anything else?"}""")
        server.say("""{"type":"session_end","follow_up":true}""")

        val voice = assertIs<AssistantEvent.Voice>(events.receive()).pcm
        assertEquals(22_050, voice.sampleRate)
        assertContentEquals(byteArrayOf(5, 6), voice.leBytes())
        assertEquals(AssistantEvent.VoiceEnd(interrupted = false), events.receive())
        assertEquals(AssistantEvent.Reply("Ten past nine. Anything else?"), events.receive())
        assertEquals(AssistantEvent.TurnEnd(followUp = true, answered = true), events.receive())
        testScheduler.runCurrent()

        val after = server.drain()
        assertTrue(after.none { it is LapinFrame.Binary }, "no audio after eot")
        assertTrue(after.filterIsInstance<LapinFrame.Text>().none { "cancel" in it.text }, "a finished turn is not cancelled")

        // The follow-up turn says so in its wake.
        h.collect(h.backend.session(trigger, mic.receiveAsFlow(), followUp = true))
        val again = server.nextJson()
        assertEquals("followup", again["source"]!!.jsonPrimitive.content)
        assertEquals(2, again["wake_id"]!!.jsonPrimitive.int)
    }

    @Test
    fun theMicEndingFirstSendsAudioEnd() = runTest {
        val h = LapinHarness(this)
        h.start()
        val server = h.online()
        val mic = Channel<Pcm16k>(Channel.UNLIMITED)
        val (events, _) = h.collect(h.backend.session(trigger, mic.receiveAsFlow()))
        server.nextJson()
        assertEquals(AssistantEvent.Listening, events.receive())
        mic.close()
        val end = server.nextJson()
        assertEquals("audio_end", end.type)
        assertEquals(1, end["wake_id"]!!.jsonPrimitive.int)
        assertEquals(AssistantEvent.Thinking, events.receive())
    }

    @Test
    fun nothingHeardEndsTheTurnWithANotice() = runTest {
        val h = LapinHarness(this)
        h.start()
        val server = h.online()
        val (events, _) = h.collect(h.backend.session(trigger, Channel<Pcm16k>().receiveAsFlow()))
        server.nextJson()
        events.receive()
        server.say("""{"type":"cancel","reason":"no_speech"}""")
        assertEquals(AssistantEvent.Notice("I did not hear anything."), events.receive())
        assertEquals(AssistantEvent.TurnEnd(followUp = false, answered = false), events.receive())
    }

    @Test
    fun closingTheScreenMidTurnCancelsItOnTheServer() = runTest {
        val h = LapinHarness(this)
        h.start()
        val server = h.online()
        val (events, job) = h.collect(h.backend.session(trigger, Channel<Pcm16k>().receiveAsFlow()))
        server.nextJson()
        events.receive()
        job.cancel()
        val cancel = server.nextJson()
        assertEquals("button", cancel.type)
        assertEquals("cancel", cancel["action"]!!.jsonPrimitive.content)
    }

    @Test
    fun aTypedTurnSendsTextAndEndsOnSessionEnd() = runTest {
        val h = LapinHarness(this, LapinConfig("ws://lapin.lan/v1/device", speakTyped = true))
        h.start()
        val server = h.online()
        val (events, _) = h.collect(h.backend.ask("  weather tomorrow? "))
        assertEquals(AssistantEvent.Question("weather tomorrow?", final = true), events.receive())
        val text = server.nextJson()
        assertEquals("text", text.type)
        assertEquals("weather tomorrow?", text["text"]!!.jsonPrimitive.content)
        assertEquals("true", text["speak"]!!.jsonPrimitive.content)
        assertEquals(AssistantEvent.Thinking, events.receive())
        server.say("""{"type":"reply","text":"","ack":"done"}""")
        server.say("""{"type":"session_end"}""")
        assertEquals(AssistantEvent.Ack("done"), events.receive())
        assertEquals(AssistantEvent.TurnEnd(followUp = false, answered = false), events.receive())
    }

    @Test
    fun toolCallsAreAnsweredWithTheirCallIdWithinTheBudget() = runTest {
        val h = LapinHarness(this)
        h.start(tools())
        val server = h.online()
        server.say("""{"type":"tool_call","call_id":"c1","name":"g2_battery","args":{}}""")
        val ok = server.nextJson()
        assertEquals("tool_result", ok.type)
        assertEquals("c1", ok["call_id"]!!.jsonPrimitive.content)
        assertEquals(80, ok["result"]!!.jsonObject["battery"]!!.jsonPrimitive.int)
        assertIs<AssistantEvent.ToolRan>(h.unsolicited.receive(), "outside a turn the run is unsolicited")

        server.say("""{"type":"tool_call","call_id":7,"name":"g2_rocket","args":{}}""")
        val unknown = server.nextJson()
        assertEquals(7, unknown["call_id"]!!.jsonPrimitive.int)
        assertTrue("g2_rocket" in unknown["result"]!!.jsonObject["error"]!!.jsonPrimitive.content)

        server.say("""{"type":"tool_call","call_id":"c3","name":"g2_silent","args":{"on":true}}""")
        val crashed = server.nextJson()
        assertTrue("glasses not connected" in crashed["result"]!!.jsonObject["error"]!!.jsonPrimitive.content)
    }

    @Test
    fun aSlowToolAnswersAnErrorBeforeTheServerGivesUp() = runTest {
        val h = LapinHarness(this)
        h.start(tools(slow = true))
        val server = h.online()
        val asked = currentTime
        server.say("""{"type":"tool_call","call_id":"c1","name":"g2_battery","args":{}}""")
        val result = server.nextJson()
        assertEquals(18_000, currentTime - asked)
        assertTrue("in time" in result["result"]!!.jsonObject["error"]!!.jsonPrimitive.content)
    }

    @Test
    fun offlineTurnsFailAtOnceAndALostLinkEndsTheTurn() = runTest {
        val h = LapinHarness(this)
        val (offline, _) = h.collect(h.backend.ask("hello"))
        val error = assertIs<AssistantEvent.Failed>(offline.receive()).error
        assertIs<ProviderError.Network>(error)

        h.start()
        val server = h.online()
        val (events, _) = h.collect(h.backend.ask("hello"))
        events.receive()
        server.nextJson()
        server.hangUp()
        events.receive() // Thinking
        assertIs<AssistantEvent.Failed>(events.receive())
        h.online() // and it reconnects
    }

    @Test
    fun aNewTurnReplacesTheRunningOne() = runTest {
        val h = LapinHarness(this)
        h.start()
        val server = h.online()
        val (first, _) = h.collect(h.backend.ask("one"))
        first.receive()
        first.receive()
        h.collect(h.backend.ask("two"))
        val failed = assertIs<AssistantEvent.Failed>(first.receive())
        assertIs<ProviderError.Source>(failed.error)
        val sent = listOf(server.nextJson(), server.nextJson())
        assertEquals(listOf("one", "two"), sent.map { it["text"]!!.jsonPrimitive.content })
        testScheduler.runCurrent()
        val later = server.drain().filterIsInstance<LapinFrame.Text>()
        assertTrue(later.none { "\"button\"" in it.text }, "the replaced turn is not cancelled on the server")
    }

    @Test
    fun serverMessagesOutsideATurnAreUnsolicited() = runTest {
        val h = LapinHarness(this)
        h.start()
        val server = h.online()
        server.say("""{"type":"listen"}""")
        server.say("""{"type":"set","volume":140}""")
        server.say("""{"type":"error","message":"model unavailable"}""")
        assertEquals(AssistantEvent.ListenRequested, h.unsolicited.receive())
        assertEquals(AssistantEvent.Volume(100), h.unsolicited.receive())
        assertEquals(AssistantEvent.Notice("model unavailable"), h.unsolicited.receive())
        assertTrue(h.backend.confirm(yes = true))
        assertEquals("confirm_reply", server.nextJson().type)
    }

    @Test
    fun testConnectionTellsWelcomeFromPending() = runTest {
        val h = LapinHarness(this)
        val probe = backgroundScope.async { h.backend.testConnection() }
        val server = h.servers.receive()
        server.nextJson()
        server.say("""{"type":"pending"}""")
        val pending = assertIs<ProviderResult.Failed>(probe.await()).error
        assertTrue("glasses-test" in pending.message)
        assertTrue(server.closedByClient)

        val ok = backgroundScope.async { h.backend.testConnection() }
        val second = h.servers.receive()
        second.nextJson()
        second.say("""{"type":"welcome","server":"lapin","version":"2.1"}""")
        assertEquals("lapin v2.1: it knows this device", assertIs<ProviderResult.Ok<String>>(ok.await()).value)
    }

    @Test
    fun theIdentityIsMadeOnceAndKept() = runTest {
        val store = MapSecrets()
        val first = LapinIdentityStore(store).load()
        assertTrue(first.deviceId.startsWith("glasses-"))
        assertEquals(64, first.token.length)
        val again = LapinIdentityStore(store).load()
        assertEquals(first.deviceId, again.deviceId)
        assertEquals(first.token, again.token)
        assertNotEquals(first.token, LapinIdentityStore(MapSecrets()).load().token)
        assertTrue("token" !in first.toString() && first.token !in first.toString())
    }

    @Test
    fun aLockedStoreFailsTheLoadAndKeepsTheApprovedIdentity() = runTest {
        val store = LockableSecrets()
        val approved = LapinIdentityStore(store).load()
        store.locked = true
        assertFailsWith<SecretStoreUnavailableException> { LapinIdentityStore(store).load() }
        assertEquals(1, store.puts, "nothing was regenerated or overwritten")
        store.locked = false
        assertEquals(approved.token, LapinIdentityStore(store).load().token)
    }

    @Test
    fun theFactoryWantsAWebSocketUrl() {
        val factory = LapinFactory(MapSecrets())
        assertIs<SchemaResult.Invalid>(factory.schema.resolve(mapOf("url" to SettingValue.Text("http://lapin.lan"))))
        val ok = assertIs<SchemaResult.Valid>(factory.schema.resolve(mapOf("url" to SettingValue.Text("wss://lapin.lan/v1/device"))))
        assertEquals(LapinConfig("wss://lapin.lan/v1/device"), factory.config(ok.values))
    }

    private class MapSecrets : SecretStore {
        val map = mutableMapOf<String, String>()
        override suspend fun get(key: String): String? = map[key]
        override suspend fun put(key: String, value: String) { map[key] = value }
        override suspend fun delete(key: String) { map.remove(key) }
    }

    /** Like a keyring whose unlock prompt was dismissed: [get] reads null, [read] cannot tell. */
    private class LockableSecrets : SecretStore {
        val map = mutableMapOf<String, String>()
        var locked = false
        var puts = 0
        override suspend fun get(key: String): String? = if (locked) null else map[key]
        override suspend fun read(key: String): String? =
            if (locked) throw SecretStoreUnavailableException("the keyring stayed locked") else map[key]
        override suspend fun put(key: String, value: String) {
            if (key == LapinIdentityStore.TOKEN) puts++
            map[key] = value
        }
        override suspend fun delete(key: String) { map.remove(key) }
    }
}
