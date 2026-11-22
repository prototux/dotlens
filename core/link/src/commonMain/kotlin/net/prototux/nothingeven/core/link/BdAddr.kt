package net.prototux.nothingeven.core.link

import kotlin.jvm.JvmInline

/** A Bluetooth device address, always stored as upper-case `AA:BB:CC:DD:EE:FF`. */
@JvmInline
value class BdAddr private constructor(val value: String) {
    override fun toString(): String = value

    companion object {
        private val FORMAT = Regex("^[0-9A-F]{2}(:[0-9A-F]{2}){5}$")

        /** Returns null when [text] is not a colon-separated 6-byte address. */
        fun parse(text: String): BdAddr? = text.trim().uppercase().takeIf(FORMAT::matches)?.let(::BdAddr)

        /** Like [parse] but throws [IllegalArgumentException]; for constants and tests. */
        fun of(text: String): BdAddr = requireNotNull(parse(text)) { "not a Bluetooth address: '$text'" }
    }
}
