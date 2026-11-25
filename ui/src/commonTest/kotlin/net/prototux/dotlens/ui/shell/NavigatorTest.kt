package net.prototux.nothingeven.ui.shell

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NavigatorTest {
    @Test
    fun everyTabHasExactlyOneRoot() {
        Tab.entries.forEach { tab ->
            assertEquals(1, Route.entries.count { it.tab == tab && it.isRoot }, "$tab")
            assertEquals(tab, tab.root.tab)
        }
    }

    @Test
    fun openingAScreenSwitchesToItsTabAndBackReturnsToTheHub() {
        val nav = Navigator()
        nav.open(Route.Conversate)
        assertEquals(Tab.Apps, nav.state.value.tab)
        assertEquals(Route.Conversate, nav.state.value.route)

        assertTrue(nav.back())
        assertEquals(Route.Home, nav.state.value.route, "opened from Home's root, back goes to Home")
    }

    @Test
    fun eachTabKeepsItsOwnStack() {
        val nav = Navigator()
        nav.select(Tab.Apps)
        nav.open(Route.Notes)
        nav.select(Tab.Settings)
        nav.open(Route.Console)
        nav.select(Tab.Apps)
        assertEquals(Route.Notes, nav.state.value.route)
        nav.select(Tab.Settings)
        assertEquals(Route.Console, nav.state.value.route)
    }

    @Test
    fun reselectingTheShownTabGoesToItsRoot() {
        val nav = Navigator()
        nav.select(Tab.Apps)
        nav.open(Route.Notes)
        nav.select(Tab.Apps)
        assertEquals(Route.AppsHub, nav.state.value.route)
    }

    @Test
    fun aLinkFromAnotherTabComesBackToWhereItWasFollowed() {
        val nav = Navigator()
        nav.select(Tab.Apps)
        nav.open(Route.Translate)
        nav.open(Route.Providers)
        assertEquals(Tab.Settings, nav.state.value.tab)
        assertEquals("Apps", backLabel(nav.state.value))

        assertTrue(nav.back())
        assertEquals(Tab.Apps, nav.state.value.tab)
        assertEquals(Route.Translate, nav.state.value.route, "the Apps stack is untouched")
        assertNull(nav.state.value.returnTo)
    }

    @Test
    fun openingTheSameScreenTwiceDoesNotStackIt() {
        val nav = Navigator()
        nav.open(Route.Providers)
        nav.open(Route.Console)
        nav.open(Route.Providers)
        assertEquals(listOf(Route.Providers), nav.state.value.stack)
    }

    @Test
    fun backFromATabRootGoesHomeAndHomeRootHasNowhereToGo() {
        val nav = Navigator()
        nav.select(Tab.Glasses)
        assertTrue(nav.back())
        assertEquals(Route.Home, nav.state.value.route)
        assertFalse(nav.state.value.canGoBack)
        assertFalse(nav.back(), "the platform then leaves the app")
    }

    @Test
    fun theBackLabelNamesTheScreenBelow() {
        val nav = Navigator()
        nav.select(Tab.Settings)
        nav.open(Route.Providers)
        assertEquals("Settings", backLabel(nav.state.value))
        nav.open(Route.Console)
        assertEquals("Providers", backLabel(nav.state.value))
    }

    @Test
    fun aFlowThatTakesBackKeepsItFromTheHiddenTabs() {
        val nav = Navigator()
        // Opened from its own tab, so back goes to that tab's root (from Home it would return to Home).
        nav.select(Tab.Settings)
        nav.open(Route.Providers)
        var steps = 2
        nav.interceptBack { steps > 0 && steps-- > 0 }
        assertTrue(nav.back())
        assertTrue(nav.back())
        assertFalse(nav.back(), "the flow's first step: the platform may leave")
        assertEquals(Route.Providers, nav.state.value.route, "the tabs behind did not move")
        nav.interceptBack(null)
        assertTrue(nav.back())
        assertEquals(Tab.Settings.root, nav.state.value.route)
    }
}
