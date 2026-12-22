package net.prototux.dotlens.core.features.dashboard

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import net.prototux.dotlens.core.device.CalendarItem
import net.prototux.dotlens.core.device.DashboardPort
import net.prototux.dotlens.core.device.DashboardWidget
import net.prototux.dotlens.core.device.Headline
import net.prototux.dotlens.core.device.PortResult
import net.prototux.dotlens.core.device.StockQuote
import net.prototux.dotlens.core.features.FeatureContext
import net.prototux.dotlens.core.providers.ProviderError
import net.prototux.dotlens.core.providers.ProviderResult
import net.prototux.dotlens.core.providers.calendar.CalendarEvent
import net.prototux.dotlens.core.providers.calendar.CalendarProvider
import net.prototux.dotlens.core.providers.news.NewsProvider
import net.prototux.dotlens.core.providers.stocks.StocksProvider
import net.prototux.dotlens.core.providers.weather.WeatherProvider
import kotlin.math.round
import kotlin.time.Duration.Companion.days

/**
 * One connection's worth of dashboard pushes. Each widget goes out in its own push, so a widget the driver
 * cannot send (G2: weather, news and stocks are Unsupported until their wire types are confirmed) does not
 * hold back the others. Unchanged data is not pushed again (v1 `DashboardNative.changed`); a new instance
 * per connection makes the first refresh after a revive a full one.
 */
internal class DashboardRefresher(
    private val port: DashboardPort,
    private val ctx: FeatureContext,
    private val status: MutableStateFlow<DashboardStatus>,
) {
    private val shown = mutableMapOf<WidgetKind, DashboardWidget>()
    private val unsupported = mutableSetOf<WidgetKind>()

    /** Last good answer per calendar provider (by index), shown while that provider fails. */
    private val lastCalendar = mutableMapOf<Int, List<CalendarEvent>>()

    private sealed interface Fetched {
        data class Data(val widget: DashboardWidget, val problems: List<ProviderError>) : Fetched
        data class Status(val status: WidgetStatus) : Fetched
    }

    suspend fun refresh(cfg: DashboardConfig) {
        for (kind in cfg.widgets) {
            if (kind in unsupported) continue
            when (val f = fetch(kind, cfg)) {
                is Fetched.Status -> update(kind, f.status, emptyList())
                is Fetched.Data -> update(kind, push(kind, f.widget), f.problems)
            }
        }
        status.update { it.copy(lastRefresh = ctx.clock.now()) }
    }

    /** Null when the data, and what the phone says about it, is unchanged. */
    private suspend fun push(kind: WidgetKind, widget: DashboardWidget): WidgetStatus? {
        // The glasses show it already; after a failed fetch the phone still has to hear that it is good again.
        if (shown[kind] == widget) return WidgetStatus.Shown(ctx.clock.now()).takeIf { status.value.widgets[kind] !is WidgetStatus.Shown }
        return when (val r = port.push(listOf(widget))) {
            PortResult.Ok -> {
                shown[kind] = widget
                WidgetStatus.Shown(ctx.clock.now())
            }
            PortResult.Unsupported -> {
                unsupported += kind
                WidgetStatus.Unsupported
            }
            else -> {
                ctx.log("dashboard: ${kind.key} push failed: $r")
                WidgetStatus.PushFailed(r)
            }
        }
    }

    private fun update(kind: WidgetKind, next: WidgetStatus?, problems: List<ProviderError>) = status.update { s ->
        s.copy(
            widgets = if (next == null) s.widgets else s.widgets + (kind to next),
            problems = s.problems + (kind to problems),
        )
    }

    private suspend fun fetch(kind: WidgetKind, cfg: DashboardConfig): Fetched = when (kind) {
        WidgetKind.Weather -> weather()
        WidgetKind.Calendar -> calendar(cfg)
        WidgetKind.Stocks -> stocks()
        WidgetKind.News -> news()
        WidgetKind.QuickList -> Fetched.Status(WidgetStatus.Placeholder(QUICKLIST_PENDING))
    }

    private suspend fun weather(): Fetched {
        val provider = ctx.providers.first(WeatherProvider) ?: return Fetched.Status(WidgetStatus.NoProvider)
        // One decimal, as v1 pushed it; finer changes are noise on a status bar.
        return provider.current().toFetched {
            DashboardWidget.Weather(round(it.temperatureC * 10) / 10, it.condition.name, it.location)
        }
    }

    private suspend fun stocks(): Fetched {
        val provider = ctx.providers.first(StocksProvider) ?: return Fetched.Status(WidgetStatus.NoProvider)
        return provider.quotes().toFetched { quotes ->
            // A source without a change field shows 0 % (v1 python `fetch_quotes`).
            DashboardWidget.Stocks(quotes.take(MAX_STOCKS).map { StockQuote(it.symbol, it.price, it.changePercent ?: 0.0) })
        }
    }

    private suspend fun news(): Fetched {
        val provider = ctx.providers.first(NewsProvider) ?: return Fetched.Status(WidgetStatus.NoProvider)
        return provider.headlines().toFetched { items ->
            DashboardWidget.News(items.map { Headline(it.title, it.source, it.summary.ifBlank { null }) })
        }
    }

    private suspend fun calendar(cfg: DashboardConfig): Fetched {
        val providers = ctx.providers.all(CalendarProvider)
        if (providers.isEmpty()) return Fetched.Status(WidgetStatus.NoProvider)
        val now = ctx.clock.now()
        val until = now + cfg.calendarDaysAhead.days
        val events = mutableListOf<CalendarEvent>()
        val problems = mutableListOf<ProviderError>()
        var answered = false
        for ((i, provider) in providers.withIndex()) {
            when (val r = provider.events(now, until)) {
                is ProviderResult.Ok -> {
                    lastCalendar[i] = r.value
                    problems += r.problems
                }
                is ProviderResult.Failed -> problems += r.error
            }
            lastCalendar[i]?.let {
                events += it
                answered = true
            }
        }
        if (!answered) return Fetched.Status(WidgetStatus.FetchFailed(problems.first()))
        val items = events.filter { (it.end ?: it.start) >= now }.sortedBy { it.start }.take(MAX_CALENDAR_ITEMS)
            .map { CalendarItem(it.title.ifBlank { NO_TITLE }, it.start, it.end, it.location) }
        return Fetched.Data(DashboardWidget.Calendar(items), problems)
    }

    private inline fun <T> ProviderResult<T>.toFetched(build: (T) -> DashboardWidget): Fetched = when (this) {
        is ProviderResult.Ok -> Fetched.Data(build(value), problems)
        is ProviderResult.Failed -> Fetched.Status(WidgetStatus.FetchFailed(error))
    }

    companion object {
        /** v1 pushed at most 8 upcoming events and 8 stocks; the firmware's slot counts are unverified on hardware. */
        const val MAX_CALENDAR_ITEMS = 8
        const val MAX_STOCKS = 8
        const val NO_TITLE = "(no title)"
        const val QUICKLIST_PENDING = "QuickList content arrives with the QuickList feature (P5)"
    }
}
