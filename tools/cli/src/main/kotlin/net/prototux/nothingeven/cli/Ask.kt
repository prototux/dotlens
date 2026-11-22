package net.prototux.nothingeven.cli

import java.nio.file.Path
import java.nio.file.Paths
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import net.prototux.nothingeven.core.data.config.FileConfigStore
import net.prototux.nothingeven.core.features.evenai.AskProgress
import net.prototux.nothingeven.core.features.evenai.BackendChoice
import net.prototux.nothingeven.core.features.evenai.EvenAiDeps
import net.prototux.nothingeven.core.features.evenai.PhoneAsk
import net.prototux.nothingeven.core.features.evenai.history.MemoryHistoryStore
import net.prototux.nothingeven.core.net.NetPolicy
import net.prototux.nothingeven.core.net.OkHttpFactory
import net.prototux.nothingeven.core.net.systemReverseLookup
import net.prototux.nothingeven.core.providers.ProviderSet
import net.prototux.nothingeven.core.providers.builtinProviders
import net.prototux.nothingeven.platform.desktop.secret.desktopSecrets
import net.prototux.nothingeven.ui.graph.live.AssistantProviders
import net.prototux.nothingeven.ui.graph.live.ProviderBuilder
import net.prototux.nothingeven.ui.graph.live.evenAiFeatureSettings
import net.prototux.nothingeven.ui.graph.live.netSettings

/**
 * `ne ask "<question>" [--config <file>] [-v]`: one typed question through the Even AI backend that config.toml
 * configures (your STT/LLM servers or lapin, with the same fallback), with the API keys from the desktop's
 * secret store; no glasses needed. The answer streams to stdout as it arrives; steps and errors go to stderr.
 * Nothing is saved: the history stays in memory.
 */
class Ask(private val question: String, private val configFile: Path, private val verbose: Boolean) {
    fun run(): Int = runBlocking {
        val store = FileConfigStore.open(configFile)
        store.loadProblem?.let {
            System.err.println("ne ask: cannot use $configFile: $it")
            return@runBlocking 2
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val secrets = withContext(Dispatchers.IO) { desktopSecrets(dataDir(), ::passphrase, ::log) }
        val http = OkHttpFactory(NetPolicy({ store.config.value.netSettings() }, ::systemReverseLookup))
        val builder = ProviderBuilder(builtinProviders(secrets = secrets.store), secrets.store, http)
        val providers = AssistantProviders(store.config, builder, scope, ::log)
        val deps = EvenAiDeps(
            history = MemoryHistoryStore(),
            services = { providers.services() },
            backends = mapOf(BackendChoice.Lapin to providers.lapin),
        )
        val settings = evenAiFeatureSettings(store.config.value)
        log("backend ${settings.backend}, config $configFile, secrets in ${secrets.backend}")
        var code = 0
        PhoneAsk(deps, ProviderSet.Empty, log = ::log).ask(question, settings).collect { p ->
            when (p) {
                is AskProgress.Reply -> {
                    print(p.chunk)
                    System.out.flush()
                }
                is AskProgress.Step -> System.err.println("[${p.text}]")
                is AskProgress.Done -> {
                    println()
                    p.error?.let {
                        System.err.println("ne ask: $it")
                        code = 1
                    }
                }
            }
        }
        scope.cancel()
        builder.close()
        code
    }

    private fun passphrase(): CharArray? = System.console()?.readPassword("Passphrase for the NothingEven secrets file: ")

    private fun log(line: String) {
        if (verbose) System.err.println(line)
    }

    companion object {
        /** `$XDG_CONFIG_HOME/nothingeven/config.toml`, else `~/.config/nothingeven/config.toml`. */
        fun defaultConfig(env: (String) -> String? = System::getenv): Path =
            (env("XDG_CONFIG_HOME")?.takeIf { it.isNotBlank() }?.let { Paths.get(it) } ?: Paths.get(System.getProperty("user.home"), ".config"))
                .resolve("nothingeven").resolve("config.toml")

        /** The desktop app's data directory, where the passphrase-protected secrets file lives (D9). */
        fun dataDir(env: (String) -> String? = System::getenv): Path =
            (env("XDG_DATA_HOME")?.takeIf { it.isNotBlank() }?.let { Paths.get(it) } ?: Paths.get(System.getProperty("user.home"), ".local", "share"))
                .resolve("nothingeven")
    }
}
