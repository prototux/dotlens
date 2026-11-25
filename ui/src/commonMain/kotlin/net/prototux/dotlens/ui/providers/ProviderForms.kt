package net.prototux.nothingeven.ui.providers

import net.prototux.nothingeven.core.providers.ProviderFactory
import net.prototux.nothingeven.core.providers.ProviderRegistry
import net.prototux.nothingeven.core.providers.settings.SchemaResult
import net.prototux.nothingeven.core.providers.settings.SettingField
import net.prototux.nothingeven.core.providers.settings.SettingType
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.model.AppSettings
import net.prototux.nothingeven.ui.model.Cleartext
import net.prototux.nothingeven.ui.model.CleartextState
import net.prototux.nothingeven.ui.model.DashboardOwned
import net.prototux.nothingeven.ui.model.Parsed
import net.prototux.nothingeven.ui.model.ProviderRef
import net.prototux.nothingeven.ui.model.SecretRef
import net.prototux.nothingeven.ui.model.cleartextState
import net.prototux.nothingeven.ui.model.cleartextWarning
import kotlin.time.Instant

data class FactoryOption(val id: String, val label: String, val evenCloud: Boolean)

/** A field's `http://` or `ws://` host and its D52 state. */
data class FieldCleartext(val host: String, val state: CleartextState) {
    /** What the field says under the value. */
    val text: String
        get() = "Plain HTTP (unencrypted) to $host: " + when (state) {
            CleartextState.Listed -> "allowed in Settings > Network."
            CleartextState.Entered -> "allowed (you entered http://)."
            CleartextState.Unsaved -> "allowed once saved (you entered http://)."
            CleartextState.NotAllowed -> "not allowed."
        }
}

/** The last connection test of one provider this session; [at] is when it ended. */
data class TestState(val testing: Boolean = false, val result: Outcome? = null, val at: Instant? = null)

data class FieldUi(
    val field: SettingField,
    /** The draft, else the saved value. For a secret: only what is typed now, never the stored value. */
    val text: String,
    /** The schema default, shown greyed while the field is empty. */
    val placeholder: String?,
    val secretStored: Boolean,
    val error: String?,
    /** The D9 cleartext warning for an `http://` or `ws://` value. */
    val warning: String?,
    /** D52: the value's plain-HTTP host and whether it is allowed, for the field's Allow / Remove action. */
    val cleartext: FieldCleartext? = null,
) {
    val key: String get() = this.field.key
    val secret: Boolean get() = this.field.type == SettingType.Secret
}

/** One form per provider kind, generated from the selected implementation's settings schema. */
data class ProviderFormUi(
    val kind: String,
    val label: String,
    /** Implementations the user may pick; Even-cloud ones only while allowed for the kind's feature. */
    val options: List<FactoryOption>,
    val selected: FactoryOption?,
    /** Set when the Dashboard screen picks the implementation (its widget's provider). */
    val pickedOnDashboard: Boolean,
    /** Why nothing is selected (a pick with no implementation built yet), when [selected] is null. */
    val unavailable: String?,
    /** Only Even-cloud implementations exist for the kind and the Even cloud is closed to its feature. */
    val blockedByEvenCloud: Boolean = false,
    val fields: List<FieldUi>,
    /** The kind has fields the Dashboard screen sets (location, symbols); they are not repeated here. */
    val dashboardOwned: Boolean,
    val edited: Boolean,
    /**
     * The user has typed into this form, saved it before or stored one of its secrets. The screen shows [problems]
     * only then, so a fresh install does not open on a wall of "required" errors.
     */
    val touched: Boolean,
    /** Schema problems of the values as they stand (required field empty, out of range, cross-field rules). */
    val problems: List<String>,
    val test: TestState,
    /** Set by [ProvidersModel] from [test] and the auto-test rules. */
    val status: ProviderStatus = ProviderStatus(),
) {
    val ref: ProviderRef? get() = selected?.let { ProviderRef(kind, it.id) }

    /**
     * D52: the plain-HTTP host the last test was refused for (a draft's host is not allowed until saved), so the
     * form offers Allow instead of a dead end; null when the test was not refused for that reason.
     */
    val blockedHost: String?
        get() {
            val failed = test.result as? Outcome.Failed ?: return null
            if (!Cleartext.isBlocked(failed.detail)) return null
            return fields.mapNotNull { it.cleartext }.firstOrNull { it.state != CleartextState.Listed }?.host
        }
}

/** Drafts are by provider, then field key; a field absent from the draft shows its saved value. */
internal typealias Drafts = Map<ProviderRef, Map<String, String>>

internal class FormBuilder(private val registry: ProviderRegistry) {
    fun forms(s: AppSettings, secrets: Set<SecretRef>, drafts: Drafts, tests: Map<ProviderRef, TestState>): List<ProviderFormUi> =
        registry.factories.map { it.kind.name }.distinct().map { form(it, s, secrets, drafts, tests) }

    fun factory(kind: String, id: String, s: AppSettings): ProviderFactory<*, *>? = available(kind, s).firstOrNull { it.id == id }

    /** The implementation the user picked for [kind], falling back to the first available one. */
    fun selected(kind: String, s: AppSettings): ProviderFactory<*, *>? {
        val available = available(kind, s)
        val widget = ProviderLabels.widget(kind)
        if (widget != null) {
            val factoryId = widget.provider(s.dashboard.widget(widget).provider)?.factoryId ?: return null
            return available.firstOrNull { it.id == factoryId }
        }
        return available.firstOrNull { it.id == s.providers.selected[kind] } ?: available.firstOrNull()
    }

    private fun available(kind: String, s: AppSettings): List<ProviderFactory<*, *>> {
        val cloudOk = s.mayUseEvenCloud(ProviderLabels.feature(kind))
        return registry.factories.filter { it.kind.name == kind && (cloudOk || !it.evenCloud) }
    }

    private fun form(kind: String, s: AppSettings, secrets: Set<SecretRef>, drafts: Drafts, tests: Map<ProviderRef, TestState>): ProviderFormUi {
        val base = ProviderFormUi(
            kind = kind,
            label = ProviderLabels.kind(kind),
            options = available(kind, s).map { it.option() },
            selected = null,
            pickedOnDashboard = ProviderLabels.widget(kind) != null,
            unavailable = null,
            fields = emptyList(),
            dashboardOwned = false,
            edited = false,
            touched = false,
            problems = emptyList(),
            test = TestState(),
        )
        val factory = selected(kind, s) ?: return base.copy(unavailable = unavailable(kind, s), blockedByEvenCloud = blockedByEvenCloud(kind, s))
        val ref = ProviderRef(kind, factory.id)
        val draft = drafts[ref].orEmpty()
        val owned = DashboardOwned.keys(kind)
        val fields = factory.schema.fields.filter { it.key !in owned }.map { field(it, ref, s, secrets, draft) }
        return base.copy(
            selected = factory.option(),
            fields = fields,
            dashboardOwned = factory.schema.fields.any { it.key in owned },
            edited = draft.isNotEmpty(),
            touched = draft.isNotEmpty() || s.providers.values(ref).isNotEmpty() || secrets.any { it.provider == ref },
            problems = problems(factory, ref, s, secrets, draft).orEmpty(),
            test = tests[ref] ?: TestState(),
        )
    }

    private fun ProviderFactory<*, *>.option() = FactoryOption(id, ProviderLabels.factory(id), evenCloud)

    private fun field(f: SettingField, ref: ProviderRef, s: AppSettings, secrets: Set<SecretRef>, draft: Map<String, String>): FieldUi {
        val secret = f.type == SettingType.Secret
        val text = draft[f.key] ?: if (secret) "" else s.providers.values(ref)[f.key]?.let(FieldText::show).orEmpty()
        val error = (FieldText.parse(f, text) as? Parsed.Bad)?.problem
        val warning = if (secret) null else text.lines().firstNotNullOfOrNull { cleartextWarning(it) }
        val cleartext = if (secret) null else text.lines().firstNotNullOfOrNull(Cleartext::hostOf)?.let { host ->
            FieldCleartext(host, s.cleartextState(host, saved = draft[f.key] == null))
        }
        return FieldUi(f, text, f.default?.let(FieldText::show), SecretRef(ref, f.key) in secrets, error, warning, cleartext)
    }

    private fun blockedByEvenCloud(kind: String, s: AppSettings): Boolean {
        val all = registry.factories.filter { it.kind.name == kind }
        return ProviderLabels.widget(kind) == null && all.isNotEmpty() && all.all { it.evenCloud } &&
            !s.mayUseEvenCloud(ProviderLabels.feature(kind))
    }

    private fun unavailable(kind: String, s: AppSettings): String {
        if (blockedByEvenCloud(kind, s)) {
            return "Only an Even-cloud implementation exists, and the Even cloud is off for ${ProviderLabels.feature(kind).label}. " +
                "Turn it on in Settings to use it."
        }
        val widget = ProviderLabels.widget(kind)
        if (widget != null) {
            val choice = widget.provider(s.dashboard.widget(widget).provider)
            return "${choice?.label ?: "The picked provider"} is not built yet; pick another on the Dashboard screen"
        }
        return "No implementation available"
    }

    /**
     * Resolves the values as they would be saved, stored or typed secrets counting as present. Null when a
     * draft does not parse (its field shows the error).
     */
    fun problems(
        factory: ProviderFactory<*, *>, ref: ProviderRef, s: AppSettings, secrets: Set<SecretRef>, draft: Map<String, String>,
    ): List<String>? {
        val raw = withDraft(factory, ref, s, draft)?.plus(DashboardOwned.ownedValues(ref.kind, s.dashboard)) ?: return null
        val present = factory.schema.fields.filter { it.type == SettingType.Secret }
            .filter { SecretRef(ref, it.key) in secrets || !draft[it.key].isNullOrBlank() }
            .associate { it.key to SettingValue.Text(SECRET_PLACEHOLDER) }
        return when (val r = factory.schema.resolve(raw + present)) {
            is SchemaResult.Valid -> emptyList()
            is SchemaResult.Invalid -> r.errors.map { it.message }
        }
    }

    companion object {
        private const val SECRET_PLACEHOLDER = "stored"

        /**
         * The saved non-secret values with [draft] applied (a blank draft removes the key); null when a draft
         * does not parse. The Dashboard's own fields are not included.
         */
        fun withDraft(factory: ProviderFactory<*, *>, ref: ProviderRef, s: AppSettings, draft: Map<String, String>): Map<String, SettingValue>? {
            val out = s.providers.values(ref).toMutableMap()
            for (f in factory.schema.fields.filter { it.type != SettingType.Secret && it.key in draft }) {
                when (val p = FieldText.parse(f, draft.getValue(f.key))) {
                    is Parsed.Bad -> return null
                    is Parsed.Ok -> if (p.value == null) out.remove(f.key) else out[f.key] = p.value
                }
            }
            return out
        }
    }
}
