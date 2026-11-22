package net.prototux.nothingeven.core.providers.settings

/** The shape of a setting; it decides validation and the editor the UI shows. */
enum class SettingType {
    Text,
    /** A text kept in the SecretStore and masked in the UI. */
    Secret,
    /** An `http://` or `https://` URL. */
    Url,
    Integer,
    Real,
    Flag,
    TextList,
    /** One of [SettingField.choices]. */
    Choice,
    /** An ordered list of (key, value) pairs, e.g. v1's `apps = [["org.example", "Example"]]`. */
    Pairs,
}

/** A config value as read from TOML; the schema checks it against [SettingField.type]. */
sealed interface SettingValue {
    data class Text(val value: String) : SettingValue
    data class Integer(val value: Long) : SettingValue
    data class Real(val value: Double) : SettingValue
    data class Flag(val value: Boolean) : SettingValue
    data class TextList(val values: List<String>) : SettingValue
    data class Pairs(val values: List<Pair<String, String>>) : SettingValue
}

/**
 * One setting of a provider or feature. A field with no [default] that is not [required] is absent from the
 * resolved values until the user sets it (features use that to leave a glasses setting alone).
 * [choices] also constrains each element of a [SettingType.TextList] and each value of [SettingType.Pairs].
 */
data class SettingField(
    val key: String,
    val type: SettingType,
    val label: String,
    val default: SettingValue? = null,
    val required: Boolean = false,
    val choices: List<String> = emptyList(),
    val range: ClosedFloatingPointRange<Double>? = null,
    val help: String? = null,
)

data class SettingError(val key: String, val message: String)

sealed interface SchemaResult {
    data class Valid(val values: SettingValues) : SchemaResult
    data class Invalid(val errors: List<SettingError>) : SchemaResult
}

/** Cross-field rule; returns null when the values pass. */
typealias SettingCheck = (SettingValues) -> SettingError?

class SettingsSchema(val fields: List<SettingField>, private val checks: List<SettingCheck> = emptyList()) {
    init {
        require(fields.map { it.key }.toSet().size == fields.size) { "duplicate setting keys in $fields" }
    }

    /** Checks [raw] (unknown keys are ignored), applies defaults and runs the cross-field checks. */
    fun resolve(raw: Map<String, SettingValue>): SchemaResult {
        val errors = mutableListOf<SettingError>()
        val values = buildMap {
            for (field in fields) {
                val value = raw[field.key]?.let { field.coerce(it) } ?: field.default
                if (value == null) {
                    if (field.required) errors += SettingError(field.key, "${field.label} is required")
                    continue
                }
                val problem = field.check(value)
                if (problem != null) errors += SettingError(field.key, problem) else put(field.key, value)
            }
        }
        if (errors.isNotEmpty()) return SchemaResult.Invalid(errors)
        val resolved = SettingValues(values)
        val crossErrors = checks.mapNotNull { it(resolved) }
        return if (crossErrors.isEmpty()) SchemaResult.Valid(resolved) else SchemaResult.Invalid(crossErrors)
    }

    companion object {
        val Empty = SettingsSchema(emptyList())
    }
}

/** TOML has no float/int distinction a user cares about: an integer is accepted where a real is expected. */
private fun SettingField.coerce(v: SettingValue): SettingValue =
    if (type == SettingType.Real && v is SettingValue.Integer) SettingValue.Real(v.value.toDouble()) else v

private fun SettingField.check(v: SettingValue): String? {
    val typeOk = when (type) {
        SettingType.Text, SettingType.Secret, SettingType.Url, SettingType.Choice -> v is SettingValue.Text
        SettingType.Integer -> v is SettingValue.Integer
        SettingType.Real -> v is SettingValue.Real
        SettingType.Flag -> v is SettingValue.Flag
        SettingType.TextList -> v is SettingValue.TextList
        SettingType.Pairs -> v is SettingValue.Pairs
    }
    if (!typeOk) return "$label must be ${type.name.lowercase()}"
    if (required && v is SettingValue.Text && v.value.isBlank()) return "$label is required"
    if (required && v is SettingValue.TextList && v.values.isEmpty()) return "$label needs at least one entry"
    if (type == SettingType.Url && !isHttpUrl((v as SettingValue.Text).value)) return "$label must start with http:// or https://"
    val number = when (v) {
        is SettingValue.Integer -> v.value.toDouble()
        is SettingValue.Real -> v.value
        else -> null
    }
    if (number != null && range != null && number !in range) return "$label must be within ${range.start}..${range.endInclusive}"
    val picked = when (v) {
        is SettingValue.Text -> if (type == SettingType.Choice) listOf(v.value) else emptyList()
        is SettingValue.TextList -> v.values
        is SettingValue.Pairs -> v.values.map { it.second }
        else -> emptyList()
    }
    if (choices.isNotEmpty()) {
        val bad = picked.filterNot { it in choices }
        if (bad.isNotEmpty()) return "$label: unknown ${bad.joinToString()} (expected one of ${choices.joinToString()})"
    }
    return null
}

internal fun isHttpUrl(s: String): Boolean = s.startsWith("http://") || s.startsWith("https://")
