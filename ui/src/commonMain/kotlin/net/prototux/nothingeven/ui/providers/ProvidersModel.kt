package net.prototux.nothingeven.ui.providers

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import net.prototux.nothingeven.core.providers.ProviderFactory
import net.prototux.nothingeven.core.providers.settings.SettingType
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.ui.common.ActionStatus
import net.prototux.nothingeven.ui.common.ActionTracker
import net.prototux.nothingeven.ui.common.SettingsEditor
import net.prototux.nothingeven.ui.common.guarded
import net.prototux.nothingeven.ui.graph.AppGraph
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.model.AppSettings
import net.prototux.nothingeven.ui.model.Cleartext
import net.prototux.nothingeven.ui.model.DashboardOwned
import net.prototux.nothingeven.ui.model.allowingCleartext
import net.prototux.nothingeven.ui.model.withoutCleartext
import net.prototux.nothingeven.ui.model.ProviderRef
import net.prototux.nothingeven.ui.model.SecretRef
import kotlin.time.Clock

data class ProvidersUi(
    val forms: List<ProviderFormUi> = emptyList(),
    val actions: ActionStatus = ActionStatus(),
    /** Kinds asked for (or [ProviderKinds.ALWAYS_LISTED]) that no implementation in this build provides yet. */
    val missing: List<String> = emptyList(),
    /** The one kind whose row is open on the Providers screen; null when all are collapsed. */
    val expanded: String? = null,
)

/**
 * The Providers screen: per kind, which implementation answers and its settings. Edits stay drafts until
 * Save; Test checks the drafts as typed. Secrets are written to the SecretStore on Save and never shown.
 * With [kinds], only those kinds, in that order (an app's own section, e.g. Translate's `translate`).
 * Test results are kept for the model's life (the session); [opened] and a save test configured providers on
 * their own (see [AutoTest]).
 */
class ProvidersModel(
    private val graph: AppGraph,
    private val scope: CoroutineScope,
    private val kinds: List<String>? = null,
    private val clock: Clock = Clock.System,
) {
    private val actions = ActionTracker(scope)
    private val editor = SettingsEditor(graph.settings, actions, scope)
    private val builder = FormBuilder(graph.providers.registry)
    private val drafts = MutableStateFlow<Drafts>(emptyMap())
    private val tests = MutableStateFlow<Map<ProviderRef, TestState>>(emptyMap())
    private val expanded = MutableStateFlow<String?>(null)
    private var visiting = false

    val state: StateFlow<ProvidersUi> =
        combine(graph.settings.settings, graph.providers.storedSecrets, combine(drafts, tests) { d, t -> d to t }, actions.status, expanded) { s, secrets, (d, t), a, e ->
            val all = forms(s, secrets, d, t)
            val wanted = kinds ?: return@combine ProvidersUi(all, a, ProviderKinds.ALWAYS_LISTED.filter { k -> all.none { it.kind == k } }, e)
            ProvidersUi(wanted.mapNotNull { k -> all.firstOrNull { it.kind == k } }, a, wanted.filter { k -> all.none { it.kind == k } }, e)
        }.stateIn(scope, SharingStarted.Eagerly, ProvidersUi())

    /** Opens [kind]'s row and closes any other; closes it when it is the open one. */
    fun toggle(kind: String) = expanded.update { if (it == kind) null else kind }

    /** Opens [kind]'s row (a link from an app screen). */
    fun focus(kind: String) {
        expanded.value = kind
    }

    /** The Providers screen is shown: tests every configured provider once for this visit, in parallel. */
    fun opened() {
        if (visiting) return
        visiting = true
        currentForms().forEach(::autoTest)
    }

    fun closed() {
        visiting = false
    }

    /** Ignored for kinds the Dashboard picks, and for an implementation not available (Even cloud off). */
    fun select(kind: String, id: String) = editor.edit(SAVE) { s ->
        if (ProviderLabels.widget(kind) != null || builder.factory(kind, id, s) == null) s
        else s.copy(providers = s.providers.withSelected(kind, id))
    }

    fun edit(ref: ProviderRef, key: String, text: String) {
        drafts.update { it + (ref to (it[ref].orEmpty() + (key to text))) }
        tests.update { it - ref }
    }

    /**
     * D52: lists [host] in `[network] cleartext_hosts` (Settings > Network shows it); a test refused for it is
     * cleared, so the form no longer offers Allow for a result that no longer holds.
     */
    fun allowCleartext(host: String) = actions.run(allowName(host)) {
        graph.settings.update { it.allowingCleartext(host) }.also { r ->
            if (r is Outcome.Ok) tests.update { t -> t.filterValues { !Cleartext.isBlocked((it.result as? Outcome.Failed)?.detail) } }
        }
    }

    /** D52: takes [host] off the list; a URL the user entered with it stays allowed (D9). */
    fun removeCleartext(host: String) = actions.run(removeCleartextName(host)) { graph.settings.update { it.withoutCleartext(host) } }

    fun discard(ref: ProviderRef) {
        drafts.update { it - ref }
        tests.update { it - ref }
    }

    /** Saves the non-secret fields to the settings and each typed secret to the SecretStore; blocked by a field that does not parse. */
    fun save(ref: ProviderRef) = actions.run(saveName(ref)) {
        val s = graph.settings.settings.value
        val factory = builder.factory(ref.kind, ref.id, s) ?: return@run Outcome.Failed("${ProviderLabels.factory(ref.id)} is not available")
        val draft = drafts.value[ref].orEmpty()
        val values = FormBuilder.withDraft(factory, ref, s, draft)
            ?: return@run Outcome.Failed("Fix the fields marked in red first")
        val owned = DashboardOwned.keys(ref.kind)
        val saved = graph.settings.update { it.copy(providers = it.providers.withValues(ref, values - owned)) }
        if (saved !is Outcome.Ok) return@run saved
        val failed = typedSecrets(factory, draft).filter { (key, value) ->
            guarded { graph.providers.setSecret(SecretRef(ref, key), value) } !is Outcome.Ok
        }.keys
        val kept = draft.filterKeys { it in failed }
        drafts.update { if (kept.isEmpty()) it - ref else it + (ref to kept) }
        tests.update { it - ref }
        currentForms().firstOrNull { it.ref == ref }?.let(::autoTest)
        if (failed.isEmpty()) Outcome.Ok("Saved") else Outcome.Failed("Saved, but the secret store refused ${failed.joinToString()}")
    }

    fun removeSecret(ref: ProviderRef, key: String) = actions.run(removeName(ref)) {
        graph.providers.setSecret(SecretRef(ref, key), null).also { if (it is Outcome.Ok) tests.update { t -> t - ref } }
    }

    /** One request with the values as typed; secrets typed now are used, else the stored ones. */
    fun test(ref: ProviderRef) {
        val s = graph.settings.settings.value
        val factory = builder.factory(ref.kind, ref.id, s) ?: return
        val draft = drafts.value[ref].orEmpty()
        val values = FormBuilder.withDraft(factory, ref, s, draft)
        val problems = builder.problems(factory, ref, s, graph.providers.storedSecrets.value, draft)
        if (values == null || problems == null || problems.isNotEmpty()) {
            val why = problems?.joinToString("; ") ?: "Fix the fields marked in red first"
            finish(ref, Outcome.Failed(why))
            return
        }
        val typed = typedSecrets(factory, draft)
        actions.run(testName(ref)) {
            tests.update { it + (ref to TestState(testing = true)) }
            guarded { graph.providers.test(ref, values + DashboardOwned.ownedValues(ref.kind, s.dashboard), typed) }
                .also { finish(ref, it) }
        }
    }

    fun dismissNotice() = actions.dismiss()

    /** Tests [form] as saved when [AutoTest] allows it, without a notice: the row's dot shows the result. */
    private fun autoTest(form: ProviderFormUi) {
        val ref = form.ref ?: return
        val s = graph.settings.settings.value
        val values = savedValues(ref, s)
        if (!AutoTest.eligible(form, AutoTest.refusal(form, values, graph.providers::policyRefusal))) return
        tests.update { it + (ref to TestState(testing = true)) }
        scope.launch {
            val result = withTimeoutOrNull(AutoTest.TIMEOUT) { guarded { graph.providers.test(ref, values, emptyMap()) } }
                ?: Outcome.Failed("No answer within ${AutoTest.TIMEOUT.inWholeSeconds} s")
            // An edit or a discard while it ran cleared the entry: the result is for values no longer shown.
            if (tests.value[ref]?.testing == true) finish(ref, result)
        }
    }

    private fun finish(ref: ProviderRef, result: Outcome) {
        tests.update { it + (ref to TestState(result = result, at = clock.now())) }
    }

    private fun savedValues(ref: ProviderRef, s: AppSettings): Map<String, SettingValue> =
        s.providers.values(ref) + DashboardOwned.ownedValues(ref.kind, s.dashboard)

    private fun currentForms(): List<ProviderFormUi> =
        forms(graph.settings.settings.value, graph.providers.storedSecrets.value, drafts.value, tests.value)
            .filter { kinds == null || it.kind in kinds }

    private fun forms(s: AppSettings, secrets: Set<SecretRef>, d: Drafts, t: Map<ProviderRef, TestState>): List<ProviderFormUi> =
        builder.forms(s, secrets, d, t).map { f ->
            val refusal = f.ref?.let { AutoTest.refusal(f, savedValues(it, s), graph.providers::policyRefusal) }
            f.copy(status = StatusRules.of(f, refusal))
        }

    private fun typedSecrets(factory: ProviderFactory<*, *>, draft: Map<String, String>): Map<String, String> {
        val keys = factory.schema.fields.filter { it.type == SettingType.Secret }.mapTo(mutableSetOf()) { it.key }
        return draft.filterKeys { it in keys }.filterValues { it.isNotBlank() }.mapValues { it.value.trim() }
    }

    companion object {
        const val SAVE = "Save provider"

        fun saveName(ref: ProviderRef) = "Save ${ProviderLabels.factory(ref.id)}"
        fun removeName(ref: ProviderRef) = "Remove ${ProviderLabels.factory(ref.id)} secret"
        fun testName(ref: ProviderRef) = "Test ${ProviderLabels.factory(ref.id)}"
        fun allowName(host: String) = "Allow plain HTTP to $host"
        fun removeCleartextName(host: String) = "Stop allowing plain HTTP to $host"
    }
}
