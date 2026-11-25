package net.prototux.nothingeven.core.providers.translate

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.providers.llm.ChatDelta
import net.prototux.nothingeven.core.providers.llm.ChatRequest
import net.prototux.nothingeven.core.providers.llm.LlmProvider
import net.prototux.nothingeven.core.providers.llm.OpenAiChatConfig
import net.prototux.nothingeven.core.providers.http.OpenAiEndpoint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TranslateLanguagesTest {
    @Test
    fun everyPickerLanguageHasACodeAndAName() {
        assertEquals(25, TranslateLanguages.ALL.size)
        assertEquals(TranslateLanguages.ALL.size, TranslateLanguages.ALL.map { it.first }.toSet().size)
        assertEquals("Hebrew", TranslateLanguages.name("HE"))
        assertNull(TranslateLanguages.name("xx"))
        assertEquals("vi", languageCode("Vietnamese"))
        assertEquals("Thai", languageName("th"))
        assertEquals("xx", languageName("xx"))
        assertEquals("Klingon", languageName("Klingon"))
    }

    @Test
    fun theLlmPromptNamesTheLanguagesTheGlassesPick() = runTest {
        var system = ""
        val llm = object : LlmProvider {
            override fun chat(r: ChatRequest): Flow<ChatDelta> {
                system = r.messages.first().content.orEmpty()
                return flowOf(ChatDelta.Text("Hej"), ChatDelta.Done("stop"))
            }
        }
        val endpoint = OpenAiEndpoint("http://llm.lan/v1/chat/completions", apiKey = null, model = "m")
        val cfg = LlmTranslateConfig(OpenAiChatConfig(endpoint, temperature = null, maxTokens = null, stream = false), "auto", "en", "From {source} to {target}.")
        LlmTranslate(cfg, llm).translate("Hello", source = "en", target = "da")
        assertEquals("From English to Danish.", system)
    }
}
