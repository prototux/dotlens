package net.prototux.nothingeven.core.features.evenai.suggest

import net.prototux.nothingeven.core.device.GlassesNotification
import net.prototux.nothingeven.core.device.Suggestion
import net.prototux.nothingeven.core.features.evenai.LocalTime
import net.prototux.nothingeven.core.features.evenai.history.HistoryStore
import net.prototux.nothingeven.core.features.evenai.tools.NoteList
import net.prototux.nothingeven.core.features.evenai.tools.TaskList
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.calendar.CalendarProvider
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

/** Where home-screen suggestions come from (PLAN §4b), each one switched on and off by the user. */
enum class SuggestionKind { Calendar, QuickList, Notes, Notifications, RecentTopics }

/** The home screen: a greeting and up to [MAX] questions the wearer can pick. */
data class HomeScreen(val greeting: String, val suggestions: List<Suggestion>)

/** What the generator reads; an absent source gives nothing. */
class SuggestionInputs(
    val calendars: List<CalendarProvider> = emptyList(),
    val tasks: TaskList? = null,
    val notes: NoteList? = null,
    val notifications: () -> List<GlassesNotification> = { emptyList() },
    val history: HistoryStore? = null,
)

/**
 * Local suggestions instead of Even's `jarvis/ai/suggestions`: one or two per enabled source, in [SuggestionKind]
 * order, each phrased as a question the assistant can answer with its tools. A failing source is skipped.
 */
class SuggestionMaker(private val inputs: SuggestionInputs, private val local: LocalTime) {
    suspend fun home(now: Instant, enabled: Set<SuggestionKind>): HomeScreen {
        val texts = SuggestionKind.entries.filter { it in enabled }.flatMap { kind -> safely { from(kind, now) } }
        val suggestions = texts.distinct().take(MAX).mapIndexed { i, text -> Suggestion(i + 1, text) }
        return HomeScreen(greeting(now), suggestions)
    }

    fun greeting(now: Instant): String = when (local.hour(now)) {
        in 5..11 -> "Good morning"
        in 12..17 -> "Good afternoon"
        else -> "Good evening"
    }

    private suspend fun from(kind: SuggestionKind, now: Instant): List<String> = when (kind) {
        SuggestionKind.Calendar -> calendar(now)
        SuggestionKind.QuickList -> inputs.tasks?.tasks()?.count { !it.done }?.takeIf { it > 0 }
            ?.let { listOf("What's on my QuickList?") }.orEmpty()
        SuggestionKind.Notes -> inputs.notes?.recent(1).orEmpty().map { "Summarise my note \"$it\"" }
        SuggestionKind.Notifications -> if (inputs.notifications().isNotEmpty()) listOf("What did I miss?") else emptyList()
        SuggestionKind.RecentTopics -> inputs.history?.sessions(limit = RECENT_TOPICS).orEmpty().map { it.title }
    }

    private suspend fun calendar(now: Instant): List<String> {
        val events = inputs.calendars.flatMap { c ->
            when (val r = c.events(now, now + CALENDAR_AHEAD)) {
                is ProviderResult.Ok -> r.value
                is ProviderResult.Failed -> emptyList()
            }
        }.filter { it.start >= now }.sortedBy { it.start }
        val next = events.firstOrNull() ?: return emptyList()
        val whenIs = "When is ${next.title}?"
        return if (local.sameDay(now, next.start)) listOf("What's on my calendar today?", whenIs) else listOf(whenIs)
    }

    private suspend fun safely(block: suspend () -> List<String>): List<String> = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        emptyList()
    }

    companion object {
        /** Ours: the firmware's limit is unknown; three fit one screen in the official app's layout. */
        const val MAX = 3
        const val RECENT_TOPICS = 2
        val CALENDAR_AHEAD = 12.hours
    }
}
