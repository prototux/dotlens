package net.prototux.nothingeven.ui.onboarding

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.ui.common.ActionStatus
import net.prototux.nothingeven.ui.common.ActionTracker
import net.prototux.nothingeven.ui.common.SettingsEditor
import net.prototux.nothingeven.ui.common.guarded
import net.prototux.nothingeven.ui.graph.AppGraph
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.graph.PermissionItem
import net.prototux.nothingeven.ui.model.AppSettings
import net.prototux.nothingeven.ui.model.DarkMode
import net.prototux.nothingeven.ui.model.ThemeId
import net.prototux.nothingeven.ui.providers.ProvidersModel

enum class FirstRunStep(val title: String) {
    Theme("Pick a look"),
    Permissions("What the app needs"),
    Glasses("Pair your glasses"),
    Ring("Pair your ring"),
    EvenCloud("Even cloud stays off"),
    Providers("Your own servers"),
}

data class FirstRunUi(
    /** The flow covers the app; false once finished or skipped. */
    val active: Boolean = false,
    val step: FirstRunStep = FirstRunStep.Theme,
    /** The steps shown on this platform, in order (no Permissions step where nothing is asked). */
    val steps: List<FirstRunStep> = FirstRunStep.entries,
    val theme: ThemeId = ThemeId.Nothing,
    val darkMode: DarkMode = DarkMode.System,
    val permissions: List<PermissionItem> = emptyList(),
    val glassesPaired: Boolean = false,
    val ringPaired: Boolean = false,
    val actions: ActionStatus = ActionStatus(),
) {
    val index: Int get() = steps.indexOf(step).coerceAtLeast(0)
    val last: Boolean get() = index == steps.lastIndex

    /** Required permissions still missing: the glasses cannot connect without them. */
    val missingRequired: List<PermissionItem> get() = permissions.filter { it.required && !it.granted }
}

/**
 * The first-run flow: theme, permissions with their reasons, pairing from a reset state, the ring, Even cloud
 * kept off, and the way to Providers. Shown on a fresh install (nothing paired, never finished) and when the user
 * starts it again from Settings. Finishing or skipping is saved (`firstRunDone`) and also remembered for this run,
 * so a store that cannot keep the flag yet still closes the flow.
 */
class FirstRunModel(private val graph: AppGraph, private val scope: CoroutineScope) {
    private val actions = ActionTracker(scope)
    private val editor = SettingsEditor(graph.settings, actions, scope)
    private val step = MutableStateFlow(FirstRunStep.Theme)

    /** Moved past the first step (or restarted): stays up while pairing changes underneath it. */
    private val started = MutableStateFlow(false)
    private val closed = MutableStateFlow(false)

    /** Speech to text and the language model: what most features need first. */
    val providers = ProvidersModel(graph, scope, PROVIDER_KINDS)

    private data class Flags(val step: FirstRunStep, val started: Boolean, val closed: Boolean)

    private val flags = combine(step, started, closed) { s, st, c -> Flags(s, st, c) }

    val state: StateFlow<FirstRunUi> = combine(
        graph.settings.settings,
        graph.devices.pairing,
        graph.permissions.items,
        flags,
        actions.status,
    ) { s, pairing, permissions, f, a ->
        val steps = stepsFor(permissions)
        FirstRunUi(
            active = !f.closed && (f.started || needed(s, pairing?.lenses?.keys)),
            step = f.step.takeIf { it in steps } ?: steps.first(),
            steps = steps,
            theme = s.theme,
            darkMode = s.darkMode,
            permissions = permissions,
            glassesPaired = pairing?.lenses?.keys?.containsAll(Lens.entries) == true,
            ringPaired = pairing?.ring != null,
            actions = a,
        )
    }.stateIn(scope, SharingStarted.Eagerly, FirstRunUi())

    fun next() {
        val ui = state.value
        started.value = true
        if (ui.last) finish() else step.value = ui.steps[ui.index + 1]
        if (step.value == FirstRunStep.Permissions) refreshPermissions()
    }

    fun back() {
        val ui = state.value
        if (ui.index > 0) step.value = ui.steps[ui.index - 1]
    }

    /** Ends the flow now; everything chosen so far is kept. */
    fun finish() {
        closed.value = true
        editor.edit(SAVE) { it.copy(firstRunDone = true) }
    }

    /** Settings > Run setup again. */
    fun restart() {
        step.value = FirstRunStep.Theme
        started.value = true
        closed.value = false
        editor.edit(SAVE) { it.copy(firstRunDone = false) }
    }

    /** Pure UI state: never touches the link (as on the Settings screen). */
    fun setTheme(theme: ThemeId) = editor.edit(SAVE) { it.copy(theme = theme) }

    fun setDarkMode(mode: DarkMode) = editor.edit(SAVE) { it.copy(darkMode = mode) }

    fun request(permission: PermissionItem) = actions.run(askName(permission)) { graph.permissions.request(permission.id) }

    /** Reads the grants again; only a failure is reported. */
    fun refreshPermissions() {
        scope.launch {
            val outcome = guarded {
                graph.permissions.refresh()
                Outcome.Ok()
            }
            if (outcome !is Outcome.Ok) actions.report(REFRESH, outcome)
        }
    }

    fun dismissNotice() = actions.dismiss()

    companion object {
        const val SAVE = "Save setup"
        const val REFRESH = "Check permissions"
        val PROVIDER_KINDS = listOf("stt", "llm")

        fun askName(p: PermissionItem) = "Allow ${p.label}"

        /** A fresh install: never finished, and no glasses paired (an upgrade from P5 keeps its pairing). */
        fun needed(s: AppSettings, pairedLenses: Set<Lens>?): Boolean = !s.firstRunDone && pairedLenses.isNullOrEmpty()

        fun stepsFor(permissions: List<PermissionItem>): List<FirstRunStep> =
            FirstRunStep.entries.filter { it != FirstRunStep.Permissions || permissions.isNotEmpty() }
    }
}
