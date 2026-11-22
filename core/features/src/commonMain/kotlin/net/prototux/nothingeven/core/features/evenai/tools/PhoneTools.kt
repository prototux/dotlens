package net.prototux.nothingeven.core.features.evenai.tools

import net.prototux.nothingeven.core.device.CardList
import net.prototux.nothingeven.core.device.EventEntry
import net.prototux.nothingeven.core.device.GlassesNotification
import net.prototux.nothingeven.core.device.SkillCard
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.mergeSources
import kotlin.time.Duration.Companion.hours

/** Ours: what the phone knows that the assistant may read (calendar, notifications, the web search). */
internal object PhoneTools {
    private const val DEFAULT_HOURS = 24
    private const val MAX_EVENTS = 8
    private const val MAX_NOTIFICATIONS = 8
    private const val SEARCH_RESULTS = 5

    fun of(ctx: ToolContext): List<Tool> = buildList {
        if (ctx.calendars.isNotEmpty()) add(Tool(calendarSpec) { a -> calendar(ctx, a) })
        ctx.recentNotifications?.let { source ->
            add(Tool(spec("recent_notifications", "The newest phone notifications the glasses were sent.")) { recent(ctx, source()) })
        }
        ctx.search?.let { search ->
            add(Tool(spec("web_search", "Search the web.", text("query", "what to search for", required = true))) { a ->
                val q = a.text("query") ?: return@Tool ToolResult.error("no query given")
                when (val r = search.search(q, SEARCH_RESULTS)) {
                    is ProviderResult.Ok ->
                        ToolResult.ok(r.value.joinToString("\n") { "${it.title}: ${it.snippet} (${it.url})" }.ifEmpty { "no results" })
                    is ProviderResult.Failed -> ToolResult.error("search failed: ${r.error.message}")
                }
            })
        }
    }

    private val calendarSpec = spec(
        "calendar_events", "The wearer's calendar events from now on.",
        int("hours", "how far ahead, in hours", 1, 24 * 14),
    )

    private suspend fun calendar(ctx: ToolContext, a: ToolArgs): ToolResult {
        val now = ctx.clock.now()
        val until = now + (a.int("hours") ?: DEFAULT_HOURS).hours
        val events = when (val r = mergeSources(ctx.calendars.map { it.events(now, until) })) {
            is ProviderResult.Ok -> r.value.sortedBy { it.start }.take(MAX_EVENTS)
            is ProviderResult.Failed -> return ToolResult.error("calendar unavailable: ${r.error.message}")
        }
        if (events.isEmpty()) return ToolResult.ok("no events")
        val entries = events.map { e -> EventEntry(e.title, if (e.allDay) "all day" else ctx.local.clock(e.start), e.location) }
        ctx.cards.show { SkillCard.Items(it, "Calendar", CardList.Events(entries)) }
        val listed = events.joinToString("; ") { e -> "${ctx.local.stamp(e.start)} ${e.title}" + (e.location?.let { " at $it" } ?: "") }
        return ToolResult.ok(listed)
    }

    private suspend fun recent(ctx: ToolContext, all: List<GlassesNotification>): ToolResult {
        val list = all.takeLast(MAX_NOTIFICATIONS).reversed()
        if (list.isEmpty()) return ToolResult.ok("no notifications")
        ctx.cards.show { SkillCard.Items(it, "Notifications", CardList.Texts(list.map { n -> n.title }, list.map { n -> n.appName })) }
        return ToolResult.ok(list.joinToString("; ") { "${it.appName}: ${it.title} ${it.body}".trim() })
    }
}
