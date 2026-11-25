package net.prototux.nothingeven.ui.providers

import net.prototux.nothingeven.ui.graph.Outcome
import kotlin.time.Instant

/**
 * What a provider row's dot says. [Ok] is green, [Failed] red, everything else neutral; the screen always shows
 * [ProviderStatus.label] next to the dot so the colour is never the only cue.
 */
enum class ProviderHealth { NotConfigured, Blocked, Untested, Testing, Ok, Failed }

data class ProviderStatus(
    val health: ProviderHealth = ProviderHealth.NotConfigured,
    /** Why, in plain words: what is missing, why it was not tested, what the test answered. */
    val detail: String? = null,
    /** When the last connection test ended ([ProviderHealth.Ok] and [ProviderHealth.Failed]). */
    val at: Instant? = null,
) {
    val label: String
        get() = when (health) {
            ProviderHealth.NotConfigured -> "Not set up"
            ProviderHealth.Blocked -> "Blocked by the Even-cloud switch"
            ProviderHealth.Untested -> "Not tested"
            ProviderHealth.Testing -> "Testing…"
            ProviderHealth.Ok -> "Working"
            ProviderHealth.Failed -> "Not working"
        }
}

internal object StatusRules {
    const val NOT_TESTED_YET = "Not tested yet."
    const val UNSAVED = "Unsaved changes; save or tap Test connection to check them."

    /** [skipped] is why [form] is not tested automatically (see [AutoTest.refusal]); it explains an untested row. */
    fun of(form: ProviderFormUi, skipped: String?): ProviderStatus {
        val test = form.test
        val result = test.result
        return when {
            form.blockedByEvenCloud -> ProviderStatus(ProviderHealth.Blocked, form.unavailable)
            form.ref == null -> ProviderStatus(ProviderHealth.NotConfigured, form.unavailable)
            test.testing -> ProviderStatus(ProviderHealth.Testing)
            result is Outcome.Ok -> ProviderStatus(ProviderHealth.Ok, result.detail, test.at)
            result is Outcome.Failed -> ProviderStatus(ProviderHealth.Failed, result.detail, test.at)
            result is Outcome.Unsupported -> ProviderStatus(ProviderHealth.Untested, result.detail)
            form.problems.isNotEmpty() -> ProviderStatus(ProviderHealth.NotConfigured, "Needs setting up: ${form.problems.first()}")
            !AutoTest.configured(form) -> ProviderStatus(ProviderHealth.NotConfigured, "Not set up yet.")
            form.edited -> ProviderStatus(ProviderHealth.Untested, UNSAVED)
            else -> ProviderStatus(ProviderHealth.Untested, skipped ?: NOT_TESTED_YET)
        }
    }
}
