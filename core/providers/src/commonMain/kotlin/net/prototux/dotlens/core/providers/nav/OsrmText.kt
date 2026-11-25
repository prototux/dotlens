package net.prototux.nothingeven.core.providers.nav

/** English instruction lines for OSRM steps, which carry none. Ported from evenapp v1 `backends/routing.py` `_osrm_text`. */
internal object OsrmText {
    fun instruction(type: String, modifier: String, name: String, bearingAfter: Double, exit: Int?): String {
        val onto = if (name.isNotEmpty()) " onto $name" else ""
        return when {
            type == "depart" -> "Head ${compass(bearingAfter)}$onto"
            type == "arrive" -> "Arrive at destination" + if (modifier == "left" || modifier == "right") ", on the $modifier" else ""
            type == "roundabout" || type == "rotary" ->
                if (exit != null) "At the roundabout take exit $exit$onto" else "Enter the roundabout$onto"
            type in setOf("merge", "on ramp", "off ramp", "fork") ->
                "${type.replaceFirstChar { it.uppercase() }} $modifier$onto".replace("  ", " ").trim()
            modifier == "uturn" -> "Make a U-turn$onto"
            modifier == "straight" -> "Continue straight$onto"
            type == "new name" || type == "continue" -> "Continue$onto"
            else -> "Turn $modifier$onto".trim()
        }
    }

    private val COMPASS = listOf("north", "northeast", "east", "southeast", "south", "southwest", "west", "northwest")

    fun compass(deg: Double): String = COMPASS[(((deg + 22.5) / 45).toInt() % 8 + 8) % 8]
}
