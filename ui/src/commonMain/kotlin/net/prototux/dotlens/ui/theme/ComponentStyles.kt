package net.prototux.nothingeven.ui.theme

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Shapes
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Per-theme styling of the shared components. Plain values, so tests can check them; [Themed] turns them
 * into the Material `*Colors` objects. Disabled states are derived there, the Material way.
 */
@Immutable
data class ComponentStyles(
    val card: CardStyle,
    val listItem: ListItemStyle,
    val switch: SwitchStyle,
    /** The one emphasised action of a screen or card. */
    val button: ButtonStyle,
    /** Every other action. A transparent container shows the card or page behind it. */
    val outlinedButton: ButtonStyle,
    val topBar: TopBarStyle,
    /** The bottom navigation bar; the desktop side list reuses it. */
    val navBar: NavBarStyle,
)

@Immutable
data class CardStyle(val container: Color, val content: Color, val border: Color?, val shape: Shape)

@Immutable
data class ListItemStyle(val container: Color, val headline: Color, val supporting: Color, val icon: Color, val minHeight: Dp)

@Immutable
data class SwitchStyle(
    val checkedThumb: Color,
    val checkedTrack: Color,
    val uncheckedThumb: Color,
    val uncheckedTrack: Color,
    val uncheckedBorder: Color,
)

@Immutable
data class ButtonStyle(val container: Color, val content: Color, val border: Color?, val shape: Shape, val minHeight: Dp)

@Immutable
data class TopBarStyle(val container: Color, val title: Color, val icon: Color, val height: Dp)

/**
 * [selectedIcon] sits on [indicator]; labels sit on [container]. [marker], when set, is a small dot under the
 * selected item (the Nothing theme's red accent).
 */
@Immutable
data class NavBarStyle(
    val container: Color,
    val indicator: Color,
    val selectedIcon: Color,
    val selectedLabel: Color,
    val unselected: Color,
    val divider: Color?,
    val marker: Color?,
)

/** Stock Material 3 roles; the other themes start from this and change what they style differently. */
internal fun materialComponents(c: ColorScheme, shapes: Shapes): ComponentStyles = ComponentStyles(
    card = CardStyle(c.surfaceContainerHighest, c.onSurface, border = null, shapes.medium),
    listItem = ListItemStyle(c.surfaceContainerHighest, c.onSurface, c.onSurfaceVariant, c.onSurfaceVariant, 56.dp),
    switch = SwitchStyle(c.onPrimary, c.primary, c.outline, c.surfaceContainerHighest, c.outline),
    button = ButtonStyle(c.primary, c.onPrimary, border = null, CircleShape, MIN_TOUCH_TARGET),
    outlinedButton = ButtonStyle(Color.Transparent, c.primary, c.outline, CircleShape, MIN_TOUCH_TARGET),
    topBar = TopBarStyle(c.surface, c.onSurface, c.onSurfaceVariant, 64.dp),
    navBar = NavBarStyle(
        container = c.surfaceContainer, indicator = c.secondaryContainer,
        selectedIcon = c.onSecondaryContainer, selectedLabel = c.onSurface, unselected = c.onSurfaceVariant,
        divider = null, marker = null,
    ),
)
