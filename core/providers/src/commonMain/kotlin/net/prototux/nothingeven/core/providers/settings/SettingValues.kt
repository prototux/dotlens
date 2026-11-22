package net.prototux.nothingeven.core.providers.settings

/**
 * Values that passed a [SettingsSchema]: types are checked and defaults applied, so a getter for a required
 * or defaulted key never fails. The `OrNull` getters are for optional keys.
 */
class SettingValues(private val values: Map<String, SettingValue>) {
    fun has(key: String): Boolean = key in values

    fun textOrNull(key: String): String? = (values[key] as SettingValue.Text?)?.value
    fun text(key: String): String = textOrNull(key) ?: missing(key)

    fun intOrNull(key: String): Long? = (values[key] as SettingValue.Integer?)?.value
    fun int(key: String): Long = intOrNull(key) ?: missing(key)

    fun realOrNull(key: String): Double? = (values[key] as SettingValue.Real?)?.value
    fun real(key: String): Double = realOrNull(key) ?: missing(key)

    fun flagOrNull(key: String): Boolean? = (values[key] as SettingValue.Flag?)?.value
    fun flag(key: String): Boolean = flagOrNull(key) ?: missing(key)

    fun list(key: String): List<String> = (values[key] as SettingValue.TextList?)?.values.orEmpty()
    fun pairs(key: String): List<Pair<String, String>> = (values[key] as SettingValue.Pairs?)?.values.orEmpty()

    override fun equals(other: Any?): Boolean = other is SettingValues && other.values == values
    override fun hashCode(): Int = values.hashCode()
    override fun toString(): String = "SettingValues(${values.keys})"

    private fun missing(key: String): Nothing = error("setting '$key' is not in the resolved values")
}
