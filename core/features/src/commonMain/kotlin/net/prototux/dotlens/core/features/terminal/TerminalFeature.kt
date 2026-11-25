package net.prototux.nothingeven.core.features.terminal

import kotlinx.coroutines.coroutineScope
import net.prototux.nothingeven.core.device.PortKey
import net.prototux.nothingeven.core.device.audio.AudioIn
import net.prototux.nothingeven.core.device.audio.MicPort
import net.prototux.nothingeven.core.device.terminal.TerminalPort
import net.prototux.nothingeven.core.features.Feature
import net.prototux.nothingeven.core.features.FeatureContext
import net.prototux.nothingeven.core.net.FeatureId
import net.prototux.nothingeven.core.providers.settings.SettingsSchema
import net.prototux.nothingeven.core.providers.stt.SttProvider
import net.prototux.nothingeven.core.providers.terminal.TerminalServer

/** What the Terminal feature uses besides the glasses; the app graph builds it from config.toml and the SecretStore. */
class TerminalDeps(
    /** The configured agent server, built when the wearer opens the app; null when none is set. */
    val server: suspend () -> TerminalServer? = { null },
    /** The user's speech-to-text server for voice prompts; null when none is set. */
    val stt: suspend () -> SttProvider? = { null },
    /**
     * Where voice prompts are recorded. The default is the glasses' microphone as the firmware streams it; that the
     * Terminal app's voice input streams like native Even AI is unverified on hardware.
     */
    val mic: (FeatureContext) -> AudioIn? = { it.port(MicPort)?.native },
)

/**
 * The glasses' Terminal app driven by an even-terminal server (decision D34): the wearer opens the app, picks or
 * starts a coding-agent session, speaks a prompt, follows the agent's text and tool calls, answers its permission
 * requests and questions on the query overlay, and can interrupt it. All glasses-side mappings are inferred
 * (`docs/specs/even-terminal-api.md` §6, [TerminalMapper]); nothing is verified on hardware.
 */
class TerminalFeature(private val deps: TerminalDeps = TerminalDeps()) : Feature {
    override val id = ID
    override val requires: Set<PortKey<*>> = setOf(TerminalPort)
    override val settings = SettingsSchema(listOf(Feature.enabledField(default = true)))

    override suspend fun run(ctx: FeatureContext): Unit = coroutineScope {
        val port = ctx.port(TerminalPort) ?: return@coroutineScope
        TerminalEngine(port, deps, VoiceInput(this, deps.mic(ctx), deps.stt, ctx.log), ctx.log).run()
    }

    companion object {
        val ID = FeatureId("terminal")
    }
}
