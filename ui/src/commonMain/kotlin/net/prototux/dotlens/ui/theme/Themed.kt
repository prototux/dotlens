package net.prototux.nothingeven.ui.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardColors
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItemColors
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.NavigationBarItemColors
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationDrawerItemColors
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.SwitchColors
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.TopAppBarColors
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * The current theme's [ComponentStyles] as Material `*Colors`, so screens pass `colors = Themed.cardColors()`
 * and never name a colour. Disabled colours stay Material's defaults (derived from the scheme).
 */
object Themed {
    val spec: ThemeSpec
        @Composable @ReadOnlyComposable get() = LocalThemeSpec.current

    val tokens: ThemeTokens
        @Composable @ReadOnlyComposable get() = LocalThemeSpec.current.tokens

    val components: ComponentStyles
        @Composable @ReadOnlyComposable get() = LocalThemeSpec.current.components

    @Composable
    fun cardColors(): CardColors = components.card.let {
        CardDefaults.cardColors(containerColor = it.container, contentColor = it.content)
    }

    @Composable
    fun cardBorder(): BorderStroke? = components.card.border?.let { BorderStroke(1.dp, it) }

    @Composable
    fun listItemColors(): ListItemColors = components.listItem.let {
        ListItemDefaults.colors(
            containerColor = it.container,
            headlineColor = it.headline,
            supportingColor = it.supporting,
            leadingIconColor = it.icon,
            trailingIconColor = it.icon,
        )
    }

    @Composable
    fun switchColors(): SwitchColors = components.switch.let {
        SwitchDefaults.colors(
            checkedThumbColor = it.checkedThumb,
            checkedTrackColor = it.checkedTrack,
            checkedBorderColor = Color.Transparent,
            uncheckedThumbColor = it.uncheckedThumb,
            uncheckedTrackColor = it.uncheckedTrack,
            uncheckedBorderColor = it.uncheckedBorder,
        )
    }

    @Composable
    fun buttonColors(): ButtonColors = components.button.let {
        ButtonDefaults.buttonColors(containerColor = it.container, contentColor = it.content)
    }

    @Composable
    fun outlinedButtonColors(): ButtonColors = components.outlinedButton.let {
        ButtonDefaults.outlinedButtonColors(containerColor = it.container, contentColor = it.content)
    }

    /** A disabled button keeps its outline at Material's disabled alpha. */
    @Composable
    fun outlinedButtonBorder(enabled: Boolean = true): BorderStroke? = components.outlinedButton.border?.let {
        BorderStroke(1.dp, if (enabled) it else it.copy(alpha = DISABLED_ALPHA))
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    fun topAppBarColors(): TopAppBarColors = components.topBar.let {
        TopAppBarDefaults.topAppBarColors(
            containerColor = it.container,
            scrolledContainerColor = it.container,
            navigationIconContentColor = it.icon,
            titleContentColor = it.title,
            actionIconContentColor = it.icon,
        )
    }

    @Composable
    fun navigationBarItemColors(): NavigationBarItemColors = components.navBar.let {
        NavigationBarItemDefaults.colors(
            selectedIconColor = it.selectedIcon,
            selectedTextColor = it.selectedLabel,
            indicatorColor = it.indicator,
            unselectedIconColor = it.unselected,
            unselectedTextColor = it.unselected,
        )
    }

    /** The desktop side list: the label sits on the indicator, so it takes the selected icon colour. */
    @Composable
    fun navigationDrawerItemColors(): NavigationDrawerItemColors = components.navBar.let {
        NavigationDrawerItemDefaults.colors(
            selectedContainerColor = it.indicator,
            unselectedContainerColor = Color.Transparent,
            selectedIconColor = it.selectedIcon,
            unselectedIconColor = it.unselected,
            selectedTextColor = it.selectedIcon,
            unselectedTextColor = it.unselected,
        )
    }

    private const val DISABLED_ALPHA = 0.12f
}
