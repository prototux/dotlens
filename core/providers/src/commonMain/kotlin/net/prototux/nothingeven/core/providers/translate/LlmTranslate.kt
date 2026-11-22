package net.prototux.nothingeven.core.providers.translate

import io.ktor.client.plugins.HttpTimeout
import net.prototux.nothingeven.core.net.FeatureId
import net.prototux.nothingeven.core.net.HttpFactory
import net.prototux.nothingeven.core.providers.ConnectionTest
import net.prototux.nothingeven.core.providers.ProviderFactory
import net.prototux.nothingeven.core.providers.ProviderKind
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.http.openAiEndpoint
import net.prototux.nothingeven.core.providers.http.openAiFields
import net.prototux.nothingeven.core.providers.llm.ChatMessage
import net.prototux.nothingeven.core.providers.llm.ChatRequest
import net.prototux.nothingeven.core.providers.llm.LlmProvider
import net.prototux.nothingeven.core.providers.llm.OpenAiChat
import net.prototux.nothingeven.core.providers.llm.OpenAiChatConfig
import net.prototux.nothingeven.core.providers.llm.Role
import net.prototux.nothingeven.core.providers.llm.complete
import net.prototux.nothingeven.core.providers.settings.SettingError
import net.prototux.nothingeven.core.providers.settings.SettingField
import net.prototux.nothingeven.core.providers.settings.SettingType
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.core.providers.settings.SettingValues
import net.prototux.nothingeven.core.providers.settings.SettingsSchema

/** v1 `[translate]` in `chat` mode: [prompt] has `{source}` and `{target}` placeholders. */
data class LlmTranslateConfig(val chat: OpenAiChatConfig, val source: String, val target: String, val prompt: String)

/** Translation as one chat completion. Ported from evenapp v1 `backends/openai_compat.py` `Translator.translate`. */
class LlmTranslate(private val cfg: LlmTranslateConfig, private val llm: LlmProvider) : TranslateProvider, ConnectionTest {
    override suspend fun translate(text: String, source: String?, target: String?): ProviderResult<String> {
        if (text.isBlank()) return ProviderResult.Ok("")
        val from = source ?: cfg.source
        val system = cfg.prompt
            .replace("{source}", if (isAuto(from)) "the detected language" else languageName(from))
            .replace("{target}", languageName(target ?: cfg.target))
        return llm.complete(
            ChatRequest(
                listOf(ChatMessage(Role.System, system), ChatMessage(Role.User, text)),
                temperature = TEMPERATURE,
            ),
        )
    }

    override suspend fun testConnection(): ProviderResult<String> = when (val r = translate(PROBE_TEXT)) {
        is ProviderResult.Failed -> r
        is ProviderResult.Ok -> ProviderResult.Ok("\"$PROBE_TEXT\" -> \"${r.value.take(PROBE_ECHO)}\"")
    }

    private companion object {
        /** v1: a translation should not be creative. */
        const val TEMPERATURE = 0.1
        const val PROBE_TEXT = "Good morning"
        const val PROBE_ECHO = 60
    }
}

object LlmTranslateFactory : ProviderFactory<LlmTranslateConfig, TranslateProvider> {
    override val kind: ProviderKind<TranslateProvider> = TranslateProvider
    override val id = "llm"
    override val evenCloud = false

    private const val DEFAULT_PROMPT =
        "Translate the user's text from {source} to {target}. Output only the translation, no quotes or commentary."

    override val schema = SettingsSchema(
        openAiFields(defaultModel = "gpt-4o-mini") + listOf(
            SettingField("source_lang", SettingType.Text, "From", default = SettingValue.Text("auto")),
            SettingField("target_lang", SettingType.Text, "To", default = SettingValue.Text("English")),
            SettingField("prompt", SettingType.Text, "Prompt", default = SettingValue.Text(DEFAULT_PROMPT)),
            SettingField("enable_thinking", SettingType.Flag, "Thinking", default = SettingValue.Flag(false)),
        ),
        checks = listOf(::promptHasTarget),
    )

    override fun config(values: SettingValues) = LlmTranslateConfig(
        chat = OpenAiChatConfig(
            endpoint = values.openAiEndpoint(),
            temperature = null,
            maxTokens = null,
            // One short answer: streaming buys nothing and some proxies mangle it.
            stream = false,
            enableThinking = values.flag("enable_thinking"),
        ),
        source = values.text("source_lang"),
        target = values.text("target_lang"),
        prompt = values.text("prompt"),
    )

    override fun create(cfg: LlmTranslateConfig, http: HttpFactory): TranslateProvider =
        LlmTranslate(cfg, OpenAiChat(cfg.chat, http.client(FeatureId("provider:translate/$id")) { install(HttpTimeout) }))

    private fun promptHasTarget(v: SettingValues): SettingError? =
        if ("{target}" in v.text("prompt")) null else SettingError("prompt", "The prompt must contain {target}")
}
