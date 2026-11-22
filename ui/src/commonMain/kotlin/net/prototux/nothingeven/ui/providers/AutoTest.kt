package net.prototux.nothingeven.ui.providers

import net.prototux.nothingeven.core.net.EvenCloud
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.ui.model.ProviderRef
import kotlin.time.Duration.Companion.seconds

/**
 * Which providers the Providers screen tests on its own (when it opens and after a save). Only providers the user
 * set up, with nothing unsaved, and never one that would reach Even's servers or that the network policy refuses:
 * those keep the Test connection button.
 */
internal object AutoTest {
    val TIMEOUT = 15.seconds

    const val EVEN_SERVERS = "Not tested automatically: it would contact Even's servers. Tap Test connection to check it."

    /** Set up enough to be used: valid as saved, and saved by the user (or its fields are the Dashboard's). */
    fun configured(form: ProviderFormUi): Boolean =
        form.ref != null && form.problems.isEmpty() && (form.touched || form.dashboardOwned)

    fun eligible(form: ProviderFormUi, refusal: String?): Boolean =
        configured(form) && !form.edited && !form.test.testing && refusal == null

    /**
     * Why [form] must not be tested automatically, or null. [values] are the saved values the test would use;
     * [policy] is [net.prototux.nothingeven.ui.graph.ProviderConfig.policyRefusal].
     */
    fun refusal(form: ProviderFormUi, values: Map<String, SettingValue>, policy: (ProviderRef, Map<String, SettingValue>) -> String?): String? {
        val ref = form.ref ?: return null
        if (form.selected?.evenCloud == true || ref.kind == ProviderKinds.EVEN_ACCOUNT) return EVEN_SERVERS
        if (values.values.any { it.mentionsEvenHost() }) return EVEN_SERVERS
        return policy(ref, values)?.let { "Not tested automatically: $it" }
    }

    private fun SettingValue.mentionsEvenHost(): Boolean = when (this) {
        is SettingValue.Text -> isEvenUrl(value)
        is SettingValue.TextList -> values.any(::isEvenUrl)
        is SettingValue.Pairs -> values.any { isEvenUrl(it.second) }
        else -> false
    }

    private fun isEvenUrl(text: String): Boolean {
        val rest = text.trim().substringAfter("://", "")
        if (rest.isEmpty()) return false
        val host = rest.substringBefore('/').substringBefore('?').substringBefore('#').substringAfterLast('@').substringBefore(':')
        return host.isNotEmpty() && EvenCloud.matches(host)
    }
}
