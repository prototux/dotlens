package net.prototux.nothingeven.ui.theme

import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * The screen's one emphasised action, in the theme's [ComponentStyles.button]: shape, colours and height
 * (Material's pill, the Even guideline's 6 px radius). Screens use this instead of Material's `Button`.
 */
@Composable
fun ThemedButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) {
    val style = Themed.components.button
    Button(
        onClick = onClick,
        modifier = modifier.defaultMinSize(minHeight = style.minHeight),
        enabled = enabled,
        shape = style.shape,
        colors = Themed.buttonColors(),
        content = content,
    )
}

/** Every other action, in [ComponentStyles.outlinedButton]. Screens use this instead of `OutlinedButton`. */
@Composable
fun ThemedOutlinedButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) {
    val style = Themed.components.outlinedButton
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.defaultMinSize(minHeight = style.minHeight),
        enabled = enabled,
        shape = style.shape,
        colors = Themed.outlinedButtonColors(),
        border = Themed.outlinedButtonBorder(enabled),
        content = content,
    )
}
