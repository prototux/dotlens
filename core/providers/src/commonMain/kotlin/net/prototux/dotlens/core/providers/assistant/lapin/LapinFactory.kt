package net.prototux.nothingeven.core.providers.assistant.lapin

import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.pingInterval
import net.prototux.nothingeven.core.data.SecretStore
import net.prototux.nothingeven.core.net.FeatureId
import net.prototux.nothingeven.core.net.HttpFactory
import net.prototux.nothingeven.core.providers.ProviderFactory
import net.prototux.nothingeven.core.providers.ProviderKind
import net.prototux.nothingeven.core.providers.assistant.AssistantBackend
import net.prototux.nothingeven.core.providers.http.redact
import net.prototux.nothingeven.core.providers.settings.SettingError
import net.prototux.nothingeven.core.providers.settings.SettingField
import net.prototux.nothingeven.core.providers.settings.SettingType
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.core.providers.settings.SettingValues
import net.prototux.nothingeven.core.providers.settings.SettingsSchema

/**
 * v1 `[lapin]` keys. Dropped from v1: `mic` (the caller picks the microphone and passes it to the turn),
 * `output_device`/`volume` (AudioOut's), `identity_file` (the SecretStore holds the identity).
 */
data class LapinConfig(
    val url: String,
    val name: String = "Even G2",
    val kind: String = "phone",
    val owner: String = "",
    val room: String = "",
    val followUp: Boolean = true,
    val speakTyped: Boolean = false,
    val confirmUi: Boolean = true,
    val playReplies: Boolean = false,
    val tools: Boolean = true,
    val onlyTools: List<String> = emptyList(),
    val clientVersion: String = CLIENT_VERSION,
) {
    override fun toString(): String = "LapinConfig(${redact(url)}, name=$name)"

    companion object {
        /** What the server shows as our version on its Devices page. */
        const val CLIENT_VERSION = "nothingeven"
    }
}

class LapinFactory(secrets: SecretStore) : ProviderFactory<LapinConfig, AssistantBackend> {
    /** Shared by every backend this factory builds (the live one and Test connection), so they never race. */
    private val identities = LapinIdentityStore(secrets)

    override val kind: ProviderKind<AssistantBackend> = AssistantBackend
    override val id = "lapin"
    override val evenCloud = false
    override val schema = SettingsSchema(
        listOf(
            SettingField("url", SettingType.Text, "Server", required = true, help = "ws://assistant.local:8765/v1/device"),
            SettingField("name", SettingType.Text, "Device name", default = SettingValue.Text("Even G2")),
            SettingField("kind", SettingType.Choice, "Device kind", default = SettingValue.Text("phone"), choices = listOf("phone", "desktop", "tv")),
            SettingField("owner", SettingType.Text, "Owner", default = SettingValue.Text(""), help = "The household user these glasses belong to"),
            SettingField("room", SettingType.Text, "Room", default = SettingValue.Text("")),
            SettingField("follow_up", SettingType.Flag, "Listen again after a question", default = SettingValue.Flag(true)),
            SettingField("speak_typed", SettingType.Flag, "Speak answers to typed questions", default = SettingValue.Flag(false)),
            SettingField("confirm_ui", SettingType.Flag, "Show confirmations", default = SettingValue.Flag(true)),
            SettingField("play_replies", SettingType.Flag, "Play the assistant's voice", default = SettingValue.Flag(false)),
            SettingField("tools", SettingType.Flag, "Let the assistant act on the glasses", default = SettingValue.Flag(true)),
            SettingField("only_tools", SettingType.TextList, "Only these actions", help = "Empty = all"),
        ),
        checks = listOf(::wsUrl),
    )

    override fun config(values: SettingValues) = LapinConfig(
        url = values.text("url").trim(),
        name = values.text("name").ifBlank { "Even G2" },
        kind = values.text("kind"),
        owner = values.text("owner"),
        room = values.text("room"),
        followUp = values.flag("follow_up"),
        speakTyped = values.flag("speak_typed"),
        confirmUi = values.flag("confirm_ui"),
        playReplies = values.flag("play_replies"),
        tools = values.flag("tools"),
        onlyTools = values.list("only_tools"),
    )

    override fun create(cfg: LapinConfig, http: HttpFactory): AssistantBackend {
        val client = http.client(FeatureId("provider:assistant/$id")) {
            install(WebSockets) { pingInterval = LapinProtocol.PING_INTERVAL }
        }
        return LapinBackend(cfg, KtorLapinConnector(client), identities::load)
    }

    private fun wsUrl(v: SettingValues): SettingError? {
        val url = v.text("url").trim()
        return if (url.startsWith("ws://") || url.startsWith("wss://")) null
        else SettingError("url", "The server address must start with ws:// or wss://")
    }
}
