package net.prototux.nothingeven.ui.apps.conversate

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.ui.apps.editApps
import net.prototux.nothingeven.ui.apps.refused
import net.prototux.nothingeven.ui.common.ActionStatus
import net.prototux.nothingeven.ui.common.ActionTracker
import net.prototux.nothingeven.ui.common.SettingsEditor
import net.prototux.nothingeven.ui.common.guarded
import net.prototux.nothingeven.ui.graph.AppGraph
import net.prototux.nothingeven.ui.graph.EvalEvent
import net.prototux.nothingeven.ui.graph.EvalReport
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.graph.Readiness
import net.prototux.nothingeven.ui.model.AppSettings
import net.prototux.nothingeven.ui.model.ConversateSettings
import net.prototux.nothingeven.ui.model.DecisionBackendId
import net.prototux.nothingeven.ui.model.Feature
import net.prototux.nothingeven.ui.model.ProviderRef
import net.prototux.nothingeven.ui.model.SecretRef
import net.prototux.nothingeven.ui.providers.ProvidersModel

/** One decision backend as the screen lists it. */
data class DecisionOption(val id: DecisionBackendId, val readiness: Readiness?)

/** The eval runner: one run at a time; the last report per backend stays for comparison. */
data class EvalUi(
    val running: DecisionBackendId? = null,
    val done: Int = 0,
    val total: Int = 0,
    val reports: Map<DecisionBackendId, EvalReport> = emptyMap(),
    val result: Outcome? = null,
)

data class ConversateUi(
    val settings: ConversateSettings = ConversateSettings(),
    val enabled: Boolean = true,
    val backends: List<DecisionOption> = emptyList(),
    /** The PLAN §5 P5 rule: Laya bound to localhost or protected by `LAYA_API_KEY`. */
    val layaWarning: String? = null,
    val eval: EvalUi = EvalUi(),
    val actions: ActionStatus = ActionStatus(),
)

/**
 * Conversate's decision backend (rules, Laya, Jev), cue tuning, and the eval runner. The Laya and Jev servers
 * and keys are the `decision` provider forms ([decisionProviders]); picking one here selects its form too.
 */
class ConversateModel(graph: AppGraph, private val scope: CoroutineScope) {
    private val actions = ActionTracker(scope)
    private val editor = SettingsEditor(graph.settings, actions, scope)
    private val backend = graph.apps.conversate
    private val eval = MutableStateFlow(EvalUi())
    private var evalJob: Job? = null

    val decisionProviders = ProvidersModel(graph, scope, listOf(DECISION_KIND))

    /** Talk ratio and speaker names need one (sherpa-onnx or an STT with speakers). */
    val diarisationProviders = ProvidersModel(graph, scope, listOf(DIARISATION_KIND))

    val state: StateFlow<ConversateUi> =
        combine(graph.settings.settings, backend.readiness, graph.providers.storedSecrets, eval, actions.status) { s, ready, stored, e, a ->
            s.toUi(ready, stored, e, a)
        }.stateIn(scope, SharingStarted.Eagerly, ConversateUi(graph.settings.settings.value.apps.conversate))

    fun setDecision(id: DecisionBackendId) = editor.edit(SAVE) { s ->
        val providers = if (id == DecisionBackendId.Rules) s.providers else s.providers.withSelected(DECISION_KIND, id.config)
        s.copy(providers = providers, apps = s.apps.copy(conversate = s.apps.conversate.copy(decision = id)))
    }

    fun setInsights(on: Boolean) = edit { it.copy(insights = on) }

    fun setActionItemsToQuickList(on: Boolean) = edit { it.copy(actionItemsToQuickList = on) }

    fun setCueSeconds(s: Int) {
        if (s in ConversateSettings.CUE_SECONDS) edit { it.copy(cueSeconds = s) }
    }

    fun setMaxCuesPerMinute(n: Double) {
        if (n in ConversateSettings.CUES_PER_MINUTE) edit { it.copy(maxCuesPerMinute = n) }
    }

    fun setMinWords(n: Int) {
        if (n in ConversateSettings.MIN_WORDS) edit { it.copy(minWords = n) }
    }

    /** Runs the labelled windows through [id]; refused while another run is going. */
    fun runEval(id: DecisionBackendId) {
        if (actions.refused(EVAL, if (evalJob?.isActive == true) "An evaluation is already running" else null)) return
        eval.update { it.copy(running = id, done = 0, total = 0, result = null) }
        evalJob = scope.launch {
            var report: EvalReport? = null
            var done: Outcome? = null
            val outcome = guarded {
                backend.evaluate(id).collect { e ->
                    when (e) {
                        is EvalEvent.Progress -> eval.update { it.copy(done = e.done, total = e.total) }
                        is EvalEvent.Done -> {
                            done = e.outcome
                            report = e.report
                        }
                    }
                }
                done ?: Outcome.Failed("The evaluation stopped without a result")
            }
            val scored = report
            eval.update { u -> u.copy(running = null, result = outcome, reports = if (scored == null) u.reports else u.reports + (scored.backend to scored)) }
        }
    }

    fun cancelEval() {
        if (evalJob?.isActive != true) return
        evalJob?.cancel()
        eval.update { it.copy(running = null, result = Outcome.Failed("Cancelled")) }
    }

    fun dismissNotice() = actions.dismiss()

    private fun edit(change: (ConversateSettings) -> ConversateSettings) = editor.editApps(SAVE) { it.copy(conversate = change(it.conversate)) }

    private fun AppSettings.toUi(ready: Map<DecisionBackendId, Readiness>, stored: Set<SecretRef>, e: EvalUi, a: ActionStatus): ConversateUi {
        val laya = ProviderRef(DECISION_KIND, DecisionBackendId.Laya.config)
        val layaUrl = (providers.values(laya)[LAYA_URL] as? SettingValue.Text)?.value.orEmpty()
        return ConversateUi(
            settings = apps.conversate,
            enabled = feature(Feature.Conversate).enabled,
            backends = DecisionBackendId.entries.map { id -> DecisionOption(id, ready[id]) },
            layaWarning = ConversateSettings.layaExposure(layaUrl, SecretRef(laya, LAYA_KEY) in stored),
            eval = e,
            actions = a,
        )
    }

    companion object {
        const val SAVE = "Save Conversate settings"
        const val EVAL = "Evaluate"

        /** :core:providers `DecisionModel` and `DiarisationProvider` kinds, and the Laya factory's field keys. */
        const val DECISION_KIND = "decision"
        const val DIARISATION_KIND = "diarisation"
        private const val LAYA_URL = "base_url"
        private const val LAYA_KEY = "api_key"
    }
}
