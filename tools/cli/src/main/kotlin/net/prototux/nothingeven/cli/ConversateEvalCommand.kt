package net.prototux.nothingeven.cli

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import net.prototux.nothingeven.core.data.config.FileConfigStore
import net.prototux.nothingeven.core.features.conversate.ConversateFeature
import net.prototux.nothingeven.core.features.conversate.eval.ConversateEval
import net.prototux.nothingeven.core.features.conversate.eval.EvalTranscript
import net.prototux.nothingeven.core.net.NetPolicy
import net.prototux.nothingeven.core.net.OkHttpFactory
import net.prototux.nothingeven.core.net.systemReverseLookup
import net.prototux.nothingeven.core.providers.builtinProviders
import net.prototux.nothingeven.core.providers.decision.DecisionModel
import net.prototux.nothingeven.platform.desktop.secret.desktopSecrets
import net.prototux.nothingeven.ui.graph.live.ProviderBuild
import net.prototux.nothingeven.ui.graph.live.ProviderBuilder
import net.prototux.nothingeven.ui.graph.live.featureSettings
import net.prototux.nothingeven.ui.graph.live.fromConfig
import net.prototux.nothingeven.ui.graph.live.netSettings
import net.prototux.nothingeven.ui.model.ProviderRef

/**
 * `ne conversate-eval <labelled.json> [--model rules|laya|jev] [--config <file>] [--json] [-v]`: replays a labelled
 * transcript ([EvalTranscript]) through Conversate's cue engine with config.toml's `[conversate]` thresholds and
 * prints the cue precision per kind ([net.prototux.nothingeven.core.features.conversate.eval.EvalReport]). The
 * model defaults to `[conversate] decision_model`; Laya and Jev are the servers the Providers screen configures,
 * with their keys from the desktop's secret store. Exit 0 on a report, 1 when the model failed (the rules stood
 * in, which the report says), 2 for bad arguments or input.
 */
class ConversateEvalCommand(
    private val transcript: Path,
    private val model: String?,
    private val configFile: Path,
    private val json: Boolean,
    private val verbose: Boolean,
) {
    fun run(): Int = runBlocking {
        val text = try {
            withContext(Dispatchers.IO) { Files.readString(transcript) }
        } catch (e: IOException) {
            return@runBlocking fail("cannot read $transcript: ${e.message}")
        }
        val labelled = try {
            EvalTranscript.parse(text)
        } catch (e: IllegalArgumentException) {
            return@runBlocking fail("$transcript: ${e.message}")
        }
        val store = FileConfigStore.open(configFile)
        store.loadProblem?.let { return@runBlocking fail("cannot use $configFile: $it") }
        val c = store.config.value
        val settings = c.conversate.featureSettings()
        val chosen = model ?: c.conversate.decisionModel
        val decision = if (chosen == "rules") null else (decisionModel(chosen, store) ?: return@runBlocking 2)
        log("model $chosen, ${labelled.segments.size} segment(s), config $configFile")
        val report = ConversateEval.run(labelled, decision, settings.engine, settings.minAnswerConfidence)
        println(if (json) report.toJson() else report.toText())
        if (report.modelFailure != null) 1 else 0
    }

    private suspend fun decisionModel(id: String, store: FileConfigStore): DecisionModel? {
        val secrets = withContext(Dispatchers.IO) { desktopSecrets(Ask.dataDir(), ::passphrase, ::log) }
        val http = OkHttpFactory(NetPolicy({ store.config.value.netSettings() }, ::systemReverseLookup))
        val builder = ProviderBuilder(builtinProviders(secrets = secrets.store), secrets.store, http, ::log)
        return when (val b = builder.fromConfig(store.config.value, ProviderRef("decision", id), ConversateFeature.ID)) {
            is ProviderBuild.Ok -> b.provider as? DecisionModel ?: null.also { fail("'$id' is not a decision model") }
            is ProviderBuild.Missing -> null.also { fail(b.why) }
        }
    }

    private fun fail(why: String): Int {
        System.err.println("ne conversate-eval: $why")
        return 2
    }

    private fun passphrase(): CharArray? = System.console()?.readPassword("Passphrase for the NothingEven secrets file: ")

    private fun log(line: String) {
        if (verbose) System.err.println(line)
    }
}
