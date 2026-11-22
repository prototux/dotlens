package net.prototux.nothingeven.core.features.evenai.tools

import net.prototux.nothingeven.core.device.CardApp
import net.prototux.nothingeven.core.device.CardList
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.SkillCard
import net.prototux.nothingeven.core.device.TodoEntry

/** QuickList, navigation, teleprompter, Conversate, translation, dashboard and app launch tools (v1 `tools.py`). */
internal object AppTools {
    /** v1 `g2_tasks_list` default. */
    private const val LIST_LIMIT = 10

    fun of(ctx: ToolContext): List<Tool> = buildList {
        val apps = ctx.apps
        apps.tasks?.let { addAll(taskTools(it, ctx.cards)) }
        apps.navigator?.let { nav ->
            add(Tool(navigateSpec) { a -> navigate(nav, ctx.cards, a) })
            add(Tool(spec("g2_navigate_stop", "Stop navigation.", silent = true)) { nav.stop().toTool("navigation stopped") })
        }
        apps.teleprompter?.let { addAll(telepromptTools(it)) }
        apps.conversation?.let { addAll(conversateTools(it)) }
        apps.translator?.let { t ->
            add(Tool(translateSpec) { a -> t.start(a.text("source"), a.text("target")).toTool("translation started") })
            add(Tool(spec("g2_translate_stop", "Stop live translation.", silent = true)) { t.stop().toTool("translation stopped") })
        }
        apps.refreshDashboard?.let { refresh ->
            val s = spec(
                "g2_dashboard_refresh", "Refresh the glasses' dashboard (weather, calendar, stocks, news, tasks).",
                bool("clear", "clear the stale widgets first"), silent = true,
            )
            add(Tool(s) { a -> refresh(a.bool("clear") ?: false).toTool("dashboard refreshed") })
        }
        closeApps(apps)?.let { add(it) }
        add(Tool(openSpec) { a -> open(ctx.cards, a) })
    }

    private fun taskTools(tasks: TaskList, cards: CardHost): List<Tool> = listOf(
        Tool(
            spec(
                "g2_tasks_list", "List the QuickList tasks on the glasses (open ones by default).",
                int("limit", "how many items", 1, 40), bool("all", "include the ticked ones"),
            ),
        ) { a ->
            val all = tasks.tasks()
            val shown = (if (a.bool("all") == true) all else all.filterNot { it.done }).take(a.int("limit") ?: LIST_LIMIT)
            showTasks(cards, shown)
            val listed = shown.joinToString("; ") { "#${it.id} ${it.text}" + if (it.done) " (done)" else "" }
            ToolResult.ok("${all.count { !it.done }} open: $listed")
        },
        Tool(spec("g2_task_add", "Add a task to the glasses' QuickList.", text("text", "the task, short imperative", true))) { a ->
            val item = a.text("text") ?: return@Tool ToolResult.error("no text given")
            val r = tasks.add(item)
            if (r == PortResult.Ok) showTasks(cards, tasks.tasks().filterNot { it.done }.take(LIST_LIMIT))
            r.toTool("added to QuickList: $item")
        },
        Tool(
            spec(
                "g2_task_toggle", "Tick/untick a QuickList task, by uid or by the words in it.",
                int("uid", "item id from g2_tasks_list"), text("text", "part of the task text"), silent = true,
            ),
        ) { a ->
            val needle = a.text("text")?.lowercase()
            val uid = a.int("uid")?.toLong()
            val item = tasks.tasks().firstOrNull { t -> if (uid != null) t.id == uid else needle != null && needle in t.text.lowercase() }
                ?: return@Tool ToolResult.error("no such task")
            tasks.setDone(item.id, !item.done).toTool("${item.text}: ${if (item.done) "open again" else "done"}")
        },
    )

    private suspend fun showTasks(cards: CardHost, items: List<TaskItem>) {
        cards.show { SkillCard.Items(it, "QuickList", CardList.Todos(items.map { t -> TodoEntry(t.text, done = t.done) })) }
    }

    private val navigateSpec = spec(
        "g2_navigate", "Start turn-by-turn navigation on the glasses.",
        text("destination", "place or address", required = true), text("origin", "start address, if the phone has no GPS"),
    )

    private suspend fun navigate(nav: Navigator, cards: CardHost, a: ToolArgs): ToolResult {
        val destination = a.text("destination") ?: return ToolResult.error("no destination given")
        val r = nav.start(destination, a.text("origin"))
        if (r == PortResult.Ok) cards.show { SkillCard.Launch(it, CardApp.Navigate, "Navigating to $destination") }
        return r.toTool("navigating to $destination")
    }

    private fun telepromptTools(t: Teleprompter): List<Tool> = listOf(
        Tool(
            spec(
                "g2_teleprompt_show", "Show a teleprompter script on the glasses. Without a name, the first script.",
                text("name", "script name"),
            ),
        ) { a -> t.show(a.text("name")).toTool("teleprompter showing ${a.text("name") ?: "the first script"}") },
        Tool(spec("g2_teleprompt_scroll", "Jump the teleprompter to a page number.", int("page", "from 0"), silent = true)) { a ->
            val page = a.int("page") ?: return@Tool ToolResult.error("no page given")
            t.page(page).toTool("teleprompter at page $page")
        },
        Tool(spec("g2_teleprompt_stop", "Stop the teleprompter.", silent = true)) { t.stop().toTool("teleprompter stopped") },
    )

    private fun conversateTools(c: Conversation): List<Tool> = listOf(
        Tool(
            spec(
                "g2_conversate_start", "Start Conversate: live captions and AI cues of the conversation.",
                text("note", "prep note to load, optional"),
            ),
        ) { a -> c.start(a.text("note")).toTool("Conversate started") },
        Tool(spec("g2_conversate_stop", "Stop Conversate.", silent = true)) { c.stop().toTool("Conversate stopped") },
        Tool(spec("g2_transcript", "What has been said in the current Conversate session.")) {
            ToolResult.ok(c.transcript().ifBlank { "no Conversate session is running" })
        },
    )

    private val translateSpec = spec(
        "g2_translate_start", "Start live translation on the glasses; optionally set the languages first.",
        text("source", "language heard, e.g. FR or auto"), text("target", "language shown, e.g. EN"),
    )

    private fun closeApps(apps: AppActions): Tool? {
        val stops = listOfNotNull(
            apps.translator?.let { "translation" to suspend { it.stop() } },
            apps.conversation?.let { "Conversate" to suspend { it.stop() } },
            apps.teleprompter?.let { "teleprompter" to suspend { it.stop() } },
            apps.navigator?.let { "navigation" to suspend { it.stop() } },
        )
        if (stops.isEmpty()) return null
        val s = spec(
            "g2_close_apps", "Stop whatever the glasses are running (translate, Conversate, teleprompter, navigation).",
            silent = true,
        )
        return Tool(s) {
            val failed = stops.filter { (_, stop) -> stop() != PortResult.Ok }.map { it.first }
            if (failed.isEmpty()) ToolResult.ok("stopped") else ToolResult.error("could not stop ${failed.joinToString()}")
        }
    }

    private val appNames = CardApp.entries.map { it.name.lowercase() }

    private val openSpec = spec(
        "g2_open_app", "Open one of the glasses' own apps.",
        text("app", "the app", required = true, choices = appNames),
    )

    private suspend fun open(cards: CardHost, a: ToolArgs): ToolResult {
        val name = a.text("app")?.lowercase()
        val app = CardApp.entries.firstOrNull { it.name.lowercase() == name } ?: return ToolResult.error("no app named $name")
        val shown = cards.show { SkillCard.Launch(it, app, app.name) }
        return if (shown) ToolResult.ok("${app.name} opened") else ToolResult.error("these glasses cannot open ${app.name} from Even AI")
    }
}
