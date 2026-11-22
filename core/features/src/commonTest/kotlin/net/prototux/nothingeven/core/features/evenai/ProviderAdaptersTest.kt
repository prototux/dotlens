package net.prototux.nothingeven.core.features.evenai

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import net.prototux.nothingeven.core.device.AiTrigger
import net.prototux.nothingeven.core.device.audio.Pcm16k
import net.prototux.nothingeven.core.device.audio.PcmChunk
import net.prototux.nothingeven.core.features.evenai.backend.AssistantEvent
import net.prototux.nothingeven.core.features.evenai.backend.AssistantFailure
import net.prototux.nothingeven.core.features.evenai.backend.ChatDelta
import net.prototux.nothingeven.core.features.evenai.backend.ChatMessage
import net.prototux.nothingeven.core.features.evenai.backend.ChatRequest
import net.prototux.nothingeven.core.features.evenai.backend.LinkedAssistant
import net.prototux.nothingeven.core.features.evenai.backend.ToolCall
import net.prototux.nothingeven.core.features.evenai.backend.forTurns
import net.prototux.nothingeven.core.features.evenai.tools.DeviceTools
import net.prototux.nothingeven.core.features.evenai.tools.ParamType
import net.prototux.nothingeven.core.features.evenai.tools.ToolArgs
import net.prototux.nothingeven.core.features.evenai.tools.ToolParam
import net.prototux.nothingeven.core.features.evenai.tools.ToolResult
import net.prototux.nothingeven.core.features.evenai.tools.ToolSpec
import net.prototux.nothingeven.core.providers.ProviderError
import net.prototux.nothingeven.core.providers.assistant.AssistantBackend as LinkBackend
import net.prototux.nothingeven.core.providers.assistant.AssistantEvent as LinkEvent
import net.prototux.nothingeven.core.providers.assistant.AssistantStatus
import net.prototux.nothingeven.core.providers.assistant.DeviceTools as LinkTools
import net.prototux.nothingeven.core.providers.llm.ChatDelta as PChatDelta
import net.prototux.nothingeven.core.providers.llm.ChatRequest as PChatRequest
import net.prototux.nothingeven.core.providers.llm.LlmProvider as PLlm
import net.prototux.nothingeven.core.providers.llm.Role
import net.prototux.nothingeven.core.providers.llm.ToolCall as PToolCall
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ProviderAdaptersTest {
    private val brightness = ToolSpec(
        "g2_brightness", "Set the brightness",
        listOf(ToolParam("level", ParamType.Integer, "percent", required = true, min = 0, max = 100)),
    )

    @Test
    fun theChatAdapterMapsMessagesToolsAndDeltasBothWays() = runTest {
        var seen: PChatRequest? = null
        val llm = object : PLlm {
            override fun chat(r: PChatRequest): Flow<PChatDelta> {
                seen = r
                return flowOf(
                    PChatDelta.Text("Setting it"),
                    PChatDelta.ToolCalls(listOf(PToolCall("c1", "g2_brightness", """{"level":60}"""), PToolCall("c2", "x", "not json"))),
                    PChatDelta.Done("tool_calls"),
                )
            }
        }
        val request = ChatRequest(
            listOf(
                ChatMessage.System("sys"),
                ChatMessage.User("brighter"),
                ChatMessage.Assistant("", listOf(ToolCall("c0", "g2_brightness", ToolArgs.of("level" to 40)))),
                ChatMessage.ToolResult("c0", "brightness 40%"),
            ),
            listOf(brightness),
        )
        val out = llm.forTurns().chat(request).toList()

        assertEquals(
            listOf(
                ChatDelta.Text("Setting it"),
                ChatDelta.Call(ToolCall("c1", "g2_brightness", ToolArgs.of("level" to 60))),
                ChatDelta.Call(ToolCall("c2", "x", ToolArgs())),
            ),
            out,
        )
        val sent = seen!!
        assertEquals(listOf(Role.System, Role.User, Role.Assistant, Role.Tool), sent.messages.map { it.role })
        assertEquals(null, sent.messages[2].content, "an empty assistant text goes as null next to its calls")
        assertEquals("""{"level":40}""", sent.messages[2].toolCalls.single().arguments)
        assertEquals("c0", sent.messages[3].toolCallId)
        val level = sent.tools.single().parameters["properties"]!!.jsonObject["level"]!!.jsonObject
        assertEquals("integer", level["type"]!!.jsonPrimitive.content)
        assertEquals(100, level["maximum"]!!.jsonPrimitive.int)
    }

    @Test
    fun aLinkedTurnMapsEventsVoiceAndConfirmation() = runTest {
        val link = FakeLink()
        link.turn = flow {
            emit(LinkEvent.Listening)
            emit(LinkEvent.Question("dim it", final = true))
            emit(LinkEvent.Thinking)
            link.offered!!.call("g2_brightness", JsonObject(mapOf("level" to JsonPrimitive(20))))
            emit(LinkEvent.Confirm("Dim to 20%?", "g2_brightness"))
            // The server waits for the wearer's answer before it goes on.
            assertTrue(link.confirmed.receive())
            emit(LinkEvent.Voice(PcmChunk(ShortArray(4), 22_050)))
            emit(LinkEvent.Voice(PcmChunk(ShortArray(2), 22_050)))
            emit(LinkEvent.VoiceEnd(interrupted = false))
            emit(LinkEvent.Reply("Done."))
            emit(LinkEvent.TurnEnd(followUp = true, answered = true))
        }
        val called = mutableListOf<Pair<String, ToolArgs>>()
        val tools = object : DeviceTools {
            override val specs = listOf(brightness)
            override suspend fun call(name: String, args: ToolArgs): ToolResult = ToolResult.ok("ok").also { called += name to args }
        }
        val assistant = LinkedAssistant(link, backgroundScope)
        val events = mutableListOf<AssistantEvent>()
        assistant.session(AiTrigger(AiTrigger.Kind.LongPress), emptyFlow(), tools).collect { e ->
            events += e
            if (e is AssistantEvent.Confirm) e.answer.complete(true)
        }

        assertEquals(listOf("g2_brightness" to ToolArgs.of("level" to 20)), called)
        assertEquals("g2_brightness", link.offered!!.tools.single().spec.name)
        assertEquals(AssistantEvent.Question("dim it", true), events[0])
        assertEquals(AssistantEvent.Thinking, events[1])
        assertEquals("Dim to 20%?", assertIs<AssistantEvent.Confirm>(events[2]).summary)
        val voice = assertIs<AssistantEvent.Voice>(events[3])
        assertEquals(listOf(4, 2), voice.pcm.toList().map { it.samples.size })
        assertEquals(AssistantEvent.Answer("Done."), events[4])
        assertEquals(AssistantEvent.Done(followUp = true), events[5])

        // The next spoken turn answers the follow-up question.
        link.turn = flowOf(LinkEvent.TurnEnd(followUp = false, answered = true))
        assistant.session(AiTrigger(AiTrigger.Kind.LongPress), emptyFlow(), tools).toList()
        assertEquals(listOf(false, true), link.followUps)
        assertEquals(1, link.connects, "the same tools keep the link")
    }

    @Test
    fun aLinkThatIsDownOrFailsBeforeTheQuestionIsUnreachable() = runTest {
        val link = FakeLink(comesOnline = false)
        val down = LinkedAssistant(link, backgroundScope).ask("hello", DeviceTools.NONE).toList()
        val failure = assertIs<AssistantEvent.Failed>(down.single())
        assertEquals(AssistantFailure.Unreachable, failure.failure)
        assertEquals("server.lan: refused connection", failure.detail)

        val up = FakeLink()
        up.turn = flowOf(LinkEvent.Failed(ProviderError.Network("link lost")))
        assertEquals(AssistantFailure.Unreachable, assertIs<AssistantEvent.Failed>(LinkedAssistant(up, backgroundScope).ask("hi", DeviceTools.NONE).toList().single()).failure)
        up.turn = flowOf(LinkEvent.Question("hi", true), LinkEvent.Failed(ProviderError.Network("link lost")))
        val late = LinkedAssistant(up, backgroundScope).ask("hi", DeviceTools.NONE).toList()
        assertEquals(AssistantFailure.AiServer, assertIs<AssistantEvent.Failed>(late.last()).failure)
    }

    private class FakeLink(private val comesOnline: Boolean = true) : LinkBackend {
        override val status = MutableStateFlow<AssistantStatus>(AssistantStatus.Offline("server.lan: refused connection"))
        override val unsolicited: Flow<LinkEvent> = emptyFlow()
        var turn: Flow<LinkEvent> = emptyFlow()
        var offered: LinkTools? = null
        var connects = 0
        val followUps = mutableListOf<Boolean>()
        val confirmed = Channel<Boolean>(Channel.UNLIMITED)

        override suspend fun connect(tools: LinkTools) {
            offered = tools
            connects++
            if (comesOnline) status.value = AssistantStatus.Online("server.lan")
            awaitCancellation()
        }

        override fun session(t: AiTrigger, mic: Flow<Pcm16k>, followUp: Boolean): Flow<LinkEvent> {
            followUps += followUp
            return turn
        }

        override fun ask(text: String, speak: Boolean): Flow<LinkEvent> = turn

        override suspend fun confirm(yes: Boolean): Boolean {
            confirmed.send(yes)
            return true
        }

    }
}
