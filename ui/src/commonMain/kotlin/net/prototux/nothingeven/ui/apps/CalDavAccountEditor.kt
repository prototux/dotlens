package net.prototux.nothingeven.ui.apps

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import net.prototux.nothingeven.ui.common.ActionTracker
import net.prototux.nothingeven.ui.graph.AppSecret
import net.prototux.nothingeven.ui.graph.AppSecrets
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.model.CalDavAccount
import net.prototux.nothingeven.ui.model.optionalHttpUrlProblem

data class CalDavUi(
    val account: CalDavAccount = CalDavAccount(),
    val passwordStored: Boolean = false,
    val testing: Boolean = false,
    val test: Outcome? = null,
)

/**
 * The CalDAV account fields QuickList and Notes share: URL and user name in the settings (through [save]), the
 * password in the SecretStore under [secret], and a test request through [test].
 */
class CalDavAccountEditor internal constructor(
    private val actions: ActionTracker,
    private val secrets: AppSecrets,
    private val secret: AppSecret,
    private val current: () -> CalDavAccount,
    private val save: ((CalDavAccount) -> CalDavAccount) -> Unit,
    private val test: suspend (CalDavAccount, String?) -> Outcome,
) {
    private val result = MutableStateFlow<Outcome?>(null)
    val testResult: StateFlow<Outcome?> = result.asStateFlow()

    fun ui(account: CalDavAccount, stored: Set<AppSecret>, running: Boolean, test: Outcome?) =
        CalDavUi(account, secret in stored, running, test)

    fun setUrl(url: String) {
        if (actions.refused(SAVE, optionalHttpUrlProblem(url, "The CalDAV URL"))) return
        result.value = null
        save { it.copy(url = url.trim()) }
    }

    fun setUsername(name: String) {
        result.value = null
        save { it.copy(username = name.trim()) }
    }

    fun savePassword(value: String) = actions.run(PASSWORD) { secrets.set(secret, value).also { result.value = null } }

    fun removePassword() = actions.run(PASSWORD) { secrets.set(secret, null) }

    /** Tests the saved account with the stored password. */
    fun test() {
        val account = current()
        if (actions.refused(TEST, if (!account.configured) "Enter the CalDAV URL first" else null)) return
        actions.run(TEST) { test(account, null).also { result.value = it } }
    }

    companion object {
        const val SAVE = "Save CalDAV account"
        const val PASSWORD = "Save CalDAV password"
        const val TEST = "Test CalDAV account"
    }
}
