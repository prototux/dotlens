package net.prototux.nothingeven.core.features.evenai

import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.CardApp
import net.prototux.nothingeven.core.device.CardList
import net.prototux.nothingeven.core.device.CardValue
import net.prototux.nothingeven.core.device.GlassesSettings
import net.prototux.nothingeven.core.device.GlassesStatus
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.SettingChange
import net.prototux.nothingeven.core.device.SkillCard
import net.prototux.nothingeven.core.device.Suggestion
import net.prototux.nothingeven.core.device.TurnId
import net.prototux.nothingeven.core.device.TurnRef
import net.prototux.nothingeven.core.features.FakeCalendar
import net.prototux.nothingeven.core.features.FakeNotifications
import net.prototux.nothingeven.core.features.FakeSettings
import net.prototux.nothingeven.core.features.T0
import net.prototux.nothingeven.core.features.evenai.history.AiTurnRecord
import net.prototux.nothingeven.core.features.evenai.history.MemoryHistoryStore
import net.prototux.nothingeven.core.features.evenai.suggest.SuggestionInputs
import net.prototux.nothingeven.core.features.evenai.suggest.SuggestionKind
import net.prototux.nothingeven.core.features.evenai.suggest.SuggestionMaker
import net.prototux.nothingeven.core.features.evenai.tools.AppActions
import net.prototux.nothingeven.core.features.evenai.tools.CardAnswers
import net.prototux.nothingeven.core.features.evenai.tools.CardHost
import net.prototux.nothingeven.core.features.evenai.tools.GlassesTools
import net.prototux.nothingeven.core.features.evenai.tools.ToolArgs
import net.prototux.nothingeven.core.features.evenai.tools.ToolContext
import net.prototux.nothingeven.core.link.LinkState
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.calendar.CalendarEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class GlassesToolsTest {
    private val port = FakeEvenAiPort()
    private val settings = FakeSettings(GlassesSettings(brightness = 40, headUpAngle = 30))
    private val notifications = FakeNotifications()
    private val tasks = FakeTasks()
    private val clock = object : Clock {
        override fun now(): Instant = T0
    }
    private val local = LocalTime { Duration.ZERO }

    private fun tools(apps: AppActions = AppActions(tasks = tasks), calendars: List<FakeCalendar> = emptyList()) = GlassesTools(
        ToolContext(
            settings = settings,
            notifications = notifications,
            status = { GlassesStatus(links = Lens.entries.associateWith { LinkState.Ready }, battery = mapOf(Lens.Left to 80, Lens.Right to 82)) },
            apps = apps,
            cards = CardHost(port, TurnRef(TurnId(1), 3), CardAnswers(), 20.seconds),
            calendars = calendars,
            clock = clock,
            local = local,
        ),
    )

    @Test
    fun onlyToolsTheDeviceAndAppsSupportAreOffered() {
        val names = tools(AppActions()).specs.map { it.name }.toSet()
        assertTrue(setOf("g2_battery", "g2_brightness", "g2_head_up", "g2_silent", "g2_show_notification", "g2_open_app").all { it in names })
        assertFalse("g2_task_add" in names)
        assertFalse("g2_navigate" in names)
        assertFalse("recent_notifications" in names, "notification texts are off unless the user shares them")
        assertTrue("g2_task_add" in tools().specs.map { it.name })
    }

    @Test
    fun brightnessIsSetAndShownAsAValueCard() = runTest {
        val r = tools().call("g2_brightness", ToolArgs.of("level" to 60))
        assertTrue(r.ok)
        assertEquals(listOf<SettingChange>(SettingChange.Brightness(60, auto = false)), settings.applied)
        assertEquals(CardValue.Brightness(60), (port.cards.single() as SkillCard.Value).value)

        tools().call("g2_brightness", ToolArgs.of("step" to -25))
        assertEquals(SettingChange.Brightness(15, auto = false), settings.applied.last(), "from the reported 40")
        assertTrue(tools().call("g2_brightness", ToolArgs()).text.startsWith("brightness 40%"))
    }

    @Test
    fun tasksAreAddedListedAndToggled() = runTest {
        val t = tools()
        assertTrue(t.call("g2_task_add", ToolArgs.of("text" to "buy milk")).ok)
        assertEquals("buy milk", tasks.items.single().text)
        assertTrue(port.cards.last() is SkillCard.Items)
        assertTrue(t.call("g2_task_toggle", ToolArgs.of("text" to "MILK")).ok)
        assertTrue(tasks.items.single().done)
        assertTrue(t.call("g2_tasks_list", ToolArgs.of("all" to true)).text.contains("buy milk (done)"))
    }

    @Test
    fun anAppLaunchIsALaunchCardAndFailsWithoutCards() = runTest {
        assertTrue(tools().call("g2_open_app", ToolArgs.of("app" to "teleprompt")).ok)
        assertEquals(CardApp.Teleprompt, (port.cards.single() as SkillCard.Launch).app)
        port.abilities.value = port.abilities.value.copy(cards = false)
        assertFalse(tools().call("g2_open_app", ToolArgs.of("app" to "teleprompt")).ok)
    }

    @Test
    fun badCallsAreErrorsTheModelCanRead() = runTest {
        assertFalse(tools().call("g2_fly", ToolArgs()).ok)
        assertFalse(tools().call("g2_task_add", ToolArgs()).ok)
        assertEquals("left lens 80%, right lens 82%, connected", tools().call("g2_battery", ToolArgs()).text)
    }

    @Test
    fun calendarEventsBecomeAnEventsCard() = runTest {
        val cal = FakeCalendar(ProviderResult.Ok(listOf(CalendarEvent("Standup", T0 + 1.hours, null, "Room 2", allDay = false))))
        val r = tools(calendars = listOf(cal)).call("calendar_events", ToolArgs())
        assertTrue(r.text.contains("Standup at Room 2"))
        val events = ((port.cards.single() as SkillCard.Items).list as CardList.Events).items
        assertEquals("09:00", events.single().time)
    }

    @Test
    fun suggestionsComeFromTheEnabledSources() = runTest {
        val history = MemoryHistoryStore()
        val s = history.newSession(T0)
        history.saveTurn(AiTurnRecord(history.newTurn(s, T0), s, T0, "Who won the match?", "Us."))
        tasks.add("buy milk")
        val cal = FakeCalendar(ProviderResult.Ok(listOf(CalendarEvent("Standup", T0 + 1.hours, null, null, allDay = false))))
        val maker = SuggestionMaker(SuggestionInputs(calendars = listOf(cal), tasks = tasks, history = history), local)
        val all = maker.home(T0, SuggestionKind.entries.toSet())
        assertEquals("Good morning", all.greeting)
        assertEquals(
            listOf(Suggestion(1, "What's on my calendar today?"), Suggestion(2, "When is Standup?"), Suggestion(3, "What's on my QuickList?")),
            all.suggestions,
        )
        val recent = maker.home(T0, setOf(SuggestionKind.RecentTopics))
        assertEquals(listOf("Who won the match?"), recent.suggestions.map { it.text })
        assertTrue(maker.home(T0, emptySet()).suggestions.isEmpty())
    }
}
