package net.prototux.nothingeven.platform.android.nav

import net.prototux.nothingeven.core.features.navigate.NavUpdate

/** The fields of a posted notification the CoMaps parser reads (filled from a `StatusBarNotification`). */
data class CoMapsNotification(
    val packageName: String,
    val id: Int,
    val channelId: String?,
    val title: String?,
    val text: String?,
    /** [IconFingerprint] of the large icon; null without one. */
    val icon: Long?,
)

/**
 * CoMaps' ongoing navigation notification as guidance (D28). CoMaps' `NavigationService` (comaps
 * android/app/src/main/java/app/organicmaps/routing/NavigationService.java, Apache-2.0, read 2026-11-22) posts
 * notification [NOTIFICATION_ID] on channel [CHANNEL] with the distance to the turn as the title
 * (`distToTurn.toString()`, "500 m", locale-formatted), the next street as the text, and the turn icon as the large
 * icon. No ETA, no remaining distance. The icon is matched by [CoMapsIcons]; unknown is straight.
 * Unverified on hardware: the layout on the user's CoMaps version (it is a UI notification, not an API).
 */
class CoMapsParser(private val packages: List<String> = NavLinks.COMAPS_PACKAGES) {
    private var showing = false

    /** A step for CoMaps' navigation notification; null for any other notification. */
    fun posted(n: CoMapsNotification): NavUpdate.Step? {
        if (!isNavigation(n)) return null
        val title = n.title?.trim().orEmpty()
        if (title.isEmpty()) return null
        showing = true
        return NavUpdate.Step(
            sign = CoMapsIcons.sign(n.icon),
            toTurn = CoMapsDistance.metres(title) ?: 0.0,
            road = n.text?.trim().orEmpty(),
            distanceText = title,
        )
    }

    /** True once when CoMaps' navigation notification goes away: navigation ended. */
    fun removed(packageName: String, id: Int, channelId: String?): Boolean {
        if (!showing || packageName !in packages || !(id == NOTIFICATION_ID || channelId == CHANNEL)) return false
        showing = false
        return true
    }

    private fun isNavigation(n: CoMapsNotification) = n.packageName in packages && (n.channelId == CHANNEL || n.id == NOTIFICATION_ID)

    companion object {
        const val CHANNEL = "NAVIGATION"
        const val NOTIFICATION_ID = 12345678
    }
}

/**
 * "500 m", "1.2 km", "1,2 km", "0.3 mi", "800 ft" to metres; null when the number or the unit is not one we know
 * (other scripts' unit names): the text is still shown as CoMaps wrote it.
 */
object CoMapsDistance {
    private val PATTERN = Regex("""^\s*(\d+(?:[.,]\d+)?)\s*([\p{L}.]+)\s*$""")

    private val UNITS = mapOf(
        "m" to 1.0, "km" to 1000.0, "ft" to 0.3048, "mi" to 1609.344, "yd" to 0.9144,
        // Cyrillic, which CoMaps ships.
        "м" to 1.0, "км" to 1000.0,
    )

    fun metres(text: String): Double? {
        // Thin and no-break spaces between number and unit.
        val m = PATTERN.matchEntire(text.replace(' ', ' ').replace(' ', ' ')) ?: return null
        val value = m.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return null
        val unit = UNITS[m.groupValues[2].trimEnd('.').lowercase()] ?: return null
        return value * unit
    }
}
