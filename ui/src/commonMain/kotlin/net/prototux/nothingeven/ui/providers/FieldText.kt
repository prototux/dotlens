package net.prototux.nothingeven.ui.providers

import net.prototux.nothingeven.core.providers.settings.SettingField
import net.prototux.nothingeven.core.providers.settings.SettingType
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.ui.model.Parsed

/**
 * A setting as the form's text field holds it. Lists are one entry per line (commas also split a
 * [SettingType.TextList]); [SettingType.Pairs] are `key = value` lines; flags are `true`/`false`.
 */
internal object FieldText {
    fun show(v: SettingValue): String = when (v) {
        is SettingValue.Text -> v.value
        is SettingValue.Integer -> v.value.toString()
        is SettingValue.Real -> v.value.toString()
        is SettingValue.Flag -> v.value.toString()
        is SettingValue.TextList -> v.values.joinToString("\n")
        is SettingValue.Pairs -> v.values.joinToString("\n") { "${it.first} = ${it.second}" }
    }

    /** Blank text is "not set" ([Parsed.Ok] of null), so the schema default applies. */
    fun parse(field: SettingField, text: String): Parsed<SettingValue?> {
        val t = text.trim()
        if (t.isEmpty()) return Parsed.Ok(null)
        return when (field.type) {
            SettingType.Text, SettingType.Secret, SettingType.Url, SettingType.Choice -> Parsed.Ok(SettingValue.Text(t))
            SettingType.Integer -> t.toLongOrNull()?.let { Parsed.Ok(SettingValue.Integer(it)) }
                ?: Parsed.Bad("${field.label} must be a whole number")
            SettingType.Real -> t.replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() }?.let { Parsed.Ok(SettingValue.Real(it)) }
                ?: Parsed.Bad("${field.label} must be a number")
            SettingType.Flag -> t.toBooleanStrictOrNull()?.let { Parsed.Ok(SettingValue.Flag(it)) }
                ?: Parsed.Bad("${field.label} must be true or false")
            SettingType.TextList -> Parsed.Ok(SettingValue.TextList(entries(t, splitCommas = true)))
            SettingType.Pairs -> pairs(field, t)
        }
    }

    private fun pairs(field: SettingField, t: String): Parsed<SettingValue?> {
        val lines = entries(t, splitCommas = false)
        val bad = lines.filter { '=' !in it }
        if (bad.isNotEmpty()) return Parsed.Bad("${field.label}: write each entry as key = value (${bad.first()})")
        return Parsed.Ok(SettingValue.Pairs(lines.map { it.substringBefore('=').trim() to it.substringAfter('=').trim() }))
    }

    private fun entries(t: String, splitCommas: Boolean): List<String> {
        val parts = if (splitCommas) t.split('\n', ',') else t.split('\n')
        return parts.map { it.trim() }.filter { it.isNotEmpty() }
    }
}
