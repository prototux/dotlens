package net.prototux.dotlens.ui.shell

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import net.prototux.dotlens.ui.common.Glyph

/** The four destinations of the bottom bar (phones) or the rail (wide windows). */
enum class Tab(val label: String, val glyph: Glyph) {
    Home("Home", Glyph.Home),
    Apps("Apps", Glyph.Apps),
    Glasses("Glasses", Glyph.Glasses),
    Settings("Settings", Glyph.Settings),
    ;

    val root: Route get() = Route.entries.first { it.tab == this && it.isRoot }
}

/** Every screen. A tab's root is its hub; the others open on top of it, with a way back. */
enum class Route(val title: String, val tab: Tab, val glyph: Glyph, val isRoot: Boolean = false) {
    Home("Home", Tab.Home, Glyph.Home, isRoot = true),
    AppsHub("Apps", Tab.Apps, Glyph.Apps, isRoot = true),
    GlassesHub("Glasses", Tab.Glasses, Glyph.Glasses, isRoot = true),
    SettingsHub("Settings", Tab.Settings, Glyph.Settings, isRoot = true),

    EvenAi("Even AI", Tab.Apps, Glyph.EvenAi),
    Conversate("Conversate", Tab.Apps, Glyph.Conversate),
    Brief("Live brief", Tab.Apps, Glyph.Brief),
    Translate("Translate", Tab.Apps, Glyph.Translate),
    Transcribe("Transcribe", Tab.Apps, Glyph.Transcribe),
    Teleprompt("Teleprompt", Tab.Apps, Glyph.Teleprompt),
    Navigate("Navigate", Tab.Apps, Glyph.Navigate),
    QuickList("QuickList", Tab.Apps, Glyph.QuickList),
    Notes("Notes", Tab.Apps, Glyph.Notes),
    Terminal("Terminal", Tab.Apps, Glyph.Terminal),
    Dashboard("Dashboard", Tab.Apps, Glyph.Dashboard),
    Notifications("Notifications", Tab.Apps, Glyph.Notifications),
    Plugins("Plugins", Tab.Apps, Glyph.Apps),

    GlassesSettings("Display and gestures", Tab.Glasses, Glyph.Glasses),
    Health("Ring health", Tab.Glasses, Glyph.Health),
    Firmware("Firmware", Tab.Glasses, Glyph.Firmware),

    Providers("Providers", Tab.Settings, Glyph.Providers),
    Console("Console", Tab.Settings, Glyph.Console),
}

/**
 * Each tab keeps its own stack, so switching tabs and back returns to the same screen. [returnTo] is the tab a
 * link from another tab came from (an app's "Set up in Providers"): back from that screen goes there.
 */
data class NavState(val tab: Tab = Tab.Home, val stacks: Map<Tab, List<Route>> = emptyMap(), val returnTo: Tab? = null) {
    /** Screens opened on top of [tab]'s root, oldest first. */
    val stack: List<Route> get() = stacks[tab].orEmpty()

    val route: Route get() = stack.lastOrNull() ?: tab.root

    /** Back would do something; false on Home's root (the platform then leaves the app). */
    val canGoBack: Boolean get() = stack.isNotEmpty() || tab != Tab.Home
}

/**
 * The UI's navigation state, outside composition so the platform can drive it too (Android's system back calls
 * [back]; leaving the app is its own when that returns false).
 */
class Navigator(initial: NavState = NavState()) {
    private val mutable = MutableStateFlow(initial)
    val state: StateFlow<NavState> = mutable.asStateFlow()

    /** Takes [back] while a full-screen flow covers the tabs (the first run); null gives it back to the tabs. */
    private var backHandler: (() -> Boolean)? = null

    /**
     * While [handler] is set, [back] (the system back, Escape) goes to it and never to the hidden tabs; its false
     * means "nowhere to go back to", so the platform leaves the app.
     */
    fun interceptBack(handler: (() -> Boolean)?) {
        backHandler = handler
    }

    /** Shows [tab] where the user left it; picking the tab that is already shown goes back to its root. */
    fun select(tab: Tab) = mutable.update { s ->
        if (s.tab == tab) s.copy(stacks = s.stacks - tab, returnTo = null) else s.copy(tab = tab, returnTo = null)
    }

    /** Switches to [route]'s tab and shows it there; a root clears that tab's stack, an open screen is not stacked twice. */
    fun open(route: Route) = mutable.update { s ->
        val tab = route.tab
        val stack = when {
            route.isRoot -> emptyList()
            else -> s.stacks[tab].orEmpty().takeWhile { it != route } + route
        }
        val returnTo = if (tab != s.tab && !route.isRoot) s.tab else s.returnTo.takeIf { tab == s.tab && !route.isRoot }
        NavState(tab, s.stacks + (tab to stack), returnTo)
    }

    /** Pops the shown tab's stack, else returns to Home. False when there is nowhere to go back to. */
    fun back(): Boolean {
        backHandler?.let { return it() }
        var moved = false
        mutable.update { s ->
            moved = s.canGoBack
            val popped = s.stacks + (s.tab to s.stack.dropLast(1))
            when {
                s.stack.size == 1 && s.returnTo != null -> NavState(s.returnTo, popped)
                s.stack.isNotEmpty() -> s.copy(stacks = popped)
                s.tab != Tab.Home -> s.copy(tab = Tab.Home, returnTo = null)
                else -> s
            }
        }
        return moved
    }
}

/** The navigator for screens deep in the tree (an app's "Open Providers" link); null outside the shell. */
val LocalNavigator = staticCompositionLocalOf<Navigator?> { null }

/** The screen the two-pane window shows on the right, for the hub on the left to mark; null in one pane. */
val LocalDetailRoute = compositionLocalOf<Route?> { null }
