package net.prototux.nothingeven.ui.providers

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import net.prototux.nothingeven.core.providers.ProviderFactory
import net.prototux.nothingeven.core.providers.settings.SettingType
import net.prototux.nothingeven.ui.common.ActionStatus
import net.prototux.nothingeven.ui.common.ActionTracker
import net.prototux.nothingeven.ui.common.SettingsEditor
import net.prototux.nothingeven.ui.common.guarded
import net.prototux.nothingeven.ui.graph.AppGraph
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.model.DashboardOwned
import net.prototux.nothingeven.ui.model.ProviderRef
import net.prototux.nothingeven.ui.model.SecretRef

data class ProvidersUi(
    val forms: List<ProviderFormUi> = emptyList(),
    val actions: ActionStatus = ActionStatus(),
    /** Kinds asked for (or [ProviderKinds.ALWAYS_LISTED]) that no implementation in this build provides yet. */
    val missing: List<String> = emptyList(),
)

/**
 * The Providers screen: per kind, which implementation answers and its settings. Edits stay drafts until
 * Save; Test checks the drafts as typed. Secrets are written to the SecretStore on Save and never shown.
 * With [kinds], only those kinds, in that order (an app's own section, e.g. Translate's `translate`).
 */
class ProvidersModel(private val graph: AppGraph, scope: CoroutineScope, private val kinds: List<String>? = null) {
    private val actions = ActionTracker(scope)
    private val editor = SettingsEditor(graph.settings, actions, scope)
    private val builder = FormBuilder(graph.providers.registry)
    private val drafts = MutableStateFlow<Drafts>(emptyMap())
    private val tests = MutableStateFlow<Map<ProviderRef, TestState>>(emptyMap())

    val state: StateFlow<ProvidersUi> =
        combine(graph.settings.settings, graph.providers.storedSecrets, drafts, tests, actions.status) { s, secrets, d, t, a ->
            val all = builder.forms(s, secrets, d, t)
            val wanted = kinds ?: return@combine ProvidersUi(all, a, ProviderKinds.ALWAYS_LISTED.filter { k -> all.none { it.kind == k } })
            ProvidersUi(wanted.mapNotNull { k -> all.firstOrNull { it.kind == k } }, a, wanted.filter { k -> all.none { it.kind == k } })
        }.stateIn(scope, SharingStarted.Eagerly, ProvidersUi())

    /** Ignored for kinds the Dashboard picks, and for an implementation not available (Even cloud off). */
    fun select(kind: String, id: String) = editor.edit(SAVE) { s ->
        if (ProviderLabels.widget(kind) != null || builder.factory(kind, id, s) == null) s
        else s.copy(providers = s.providers.withSelected(kind, id))
    }

    fun edit(ref: ProviderRef, key: String, text: String) {
        drafts.update { it + (ref to (it[ref].orEmpty() + (key to text))) }
        tests.update { it - ref }
    }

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
            tests.update { it + (ref to TestState(result = Outcome.Failed(why))) }
            return
        }
        val typed = typedSecrets(factory, draft)
        actions.run(testName(ref)) {
            tests.update { it + (ref to TestState(testing = true)) }
            val result = guarded { graph.providers.test(ref, values + DashboardOwned.ownedValues(ref.kind, s.dashboard), typed) }
            tests.update { it + (ref to TestState(result = result)) }
            result
        }
    }

    fun dismissNotice() = actions.dismiss()

    private fun typedSecrets(factory: ProviderFactory<*, *>, draft: Map<String, String>): Map<String, String> {
        val keys = factory.schema.fields.filter { it.type == SettingType.Secret }.mapTo(mutableSetOf()) { it.key }
        return draft.filterKeys { it in keys }.filterValues { it.isNotBlank() }.mapValues { it.value.trim() }
    }

    companion object {
        const val SAVE = "Save provider"

        fun saveName(ref: ProviderRef) = "Save ${ProviderLabels.factory(ref.id)}"
        fun removeName(ref: ProviderRef) = "Remove ${ProviderLabels.factory(ref.id)} secret"
        fun testName(ref: ProviderRef) = "Test ${ProviderLabels.factory(ref.id)}"
    }
}
