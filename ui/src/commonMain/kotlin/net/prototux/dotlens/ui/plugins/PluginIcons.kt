package net.prototux.nothingeven.ui.plugins

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp
import net.prototux.nothingeven.core.features.plugins.PluginIcon

/**
 * Plugin icons: the SVG paths of Even's pixel icons on their 32-unit grid, copied unchanged from
 * `v1/assets/even-ui/icons/<PluginIcon.source>` (packaging MIT (c) 2026 Justinas Launikonis, `evenhub-app-ui`;
 * the artwork is from Even Realities' public design-guideline Figma, see that folder's README for the licence
 * caveat). Filled, tinted with the content colour like the app's other icons.
 */
object PluginIcons {
    private val byIcon: Map<PluginIcon, ImageVector> by lazy { PluginIcon.entries.associateWith { icon(it.name, path(it)) } }

    fun of(icon: PluginIcon): ImageVector = byIcon.getValue(icon)

    internal fun path(icon: PluginIcon): String = when (icon) {
        PluginIcon.EvenHub ->
            "M13 30H4V28H13V30ZM26 30H21V28H26V30ZM4 28H2V19H4V28ZM15 28H13V19H15V28ZM21 28H19V26H21V28ZM28 28H26V26H28V28Z" +
                "M19 26H17V21H19V26ZM30 26H28V21H30V26ZM21 21H19V19H21V21ZM28 21H26V19H28V21ZM13 19H4V17H13V19ZM26 19H21V17H26V19Z" +
                "M13 15H4V13H13V15ZM28 15H19V13H28V15ZM4 13H2V4H4V13ZM15 13H13V4H15V13ZM19 13H17V4H19V13ZM30 13H28V4H30V13Z" +
                "M13 4H4V2H13V4ZM28 4H19V2H28V4Z"
        PluginIcon.TimeCounting ->
            "M27 29H5V27H27V29ZM5 27H3V5H5V27ZM29 27H27V5H29V27ZM17.9893 16.0039H15.9912V18.001H9.99512V16.001H15.9893V8.00488H17.9893V16.0039Z" +
                "M27 5H5V3H27V5Z"
        PluginIcon.Services ->
            "M18 31H14V29H18V31ZM14 29H12V27H14V29ZM27 29H18V27H27V29ZM18 27H14V25H18V27ZM29 27H27V19H29V27ZM5 21H3V19H5V21Z" +
                "M3 19H1V12H3V19ZM7 19H5V12H3V10H5V7H7V19ZM27 10H29V12H27V19H25V7H27V10ZM31 19H29V12H31V19ZM9 7H7V5H9V7Z" +
                "M25 7H23V5H25V7ZM23 5H9V3H23V5Z"
    }

    private fun icon(name: String, d: String): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, GRID, GRID).addPath(pathData = addPathNodes(d), fill = SolidColor(Color.Black)).build()

    private const val GRID = 32f
}
