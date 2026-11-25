package net.prototux.nothingeven.core.providers.firmware

import net.prototux.nothingeven.core.net.HttpFactory
import net.prototux.nothingeven.core.providers.Provider
import net.prototux.nothingeven.core.providers.ProviderFactory
import net.prototux.nothingeven.core.providers.ProviderKind
import net.prototux.nothingeven.core.providers.settings.SettingField
import net.prototux.nothingeven.core.providers.settings.SettingType
import net.prototux.nothingeven.core.providers.settings.SettingValues
import net.prototux.nothingeven.core.providers.settings.SettingsSchema

/**
 * The "Even account (firmware)" provider (D46): the Even login token and the request-signing key that Even's
 * firmware check needs, both pasted by the user and kept in the secret store (write-only on the Providers screen).
 * Nothing of Even's ships with the app: the key comes from the user's own copy of the official app
 * (`tools/re/extract_signing.sh`). An Even sign-in comes in P9 with the other Even-cloud features.
 *
 * It sends nothing itself: the firmware check reads it and goes through [EvenFirmwareClient] behind the D35 gate.
 */
class EvenFirmwareAccount private constructor(
    /** Trimmed; null when not entered. */
    val token: String?,
    /** Trimmed, without the quotes the script prints around it; null when not entered. */
    val signKey: String?,
) : Provider {
    /** What is still missing, in plain words for the screen (empty when both are entered). */
    fun missing(): List<String> = buildList {
        if (token == null) add("your Even login token")
        if (signKey == null) add("the firmware signing key")
    }

    /**
     * Why the entered values cannot be right, in plain words; null when they look usable. Checked before anything is
     * sent, so a mistyped key fails here rather than as an unexplained refusal from Even's servers.
     */
    fun problem(): String? = when {
        signKey != null && !KEY_SHAPE.matches(signKey) ->
            "the firmware signing key should be the 64 characters (0-9 and a-f) that extract_signing.sh prints; " +
                "paste it again in Providers"
        token != null && token.any { it.isWhitespace() } -> "the Even login token contains spaces; paste it again in Providers"
        else -> null
    }

    /** For [EvenFirmwareClient]; [FirmwareCredentials.missing] reports what is absent. */
    fun credentials(hmac: Hmac): FirmwareCredentials = FirmwareCredentials(token, signKey, hmac)

    override fun toString(): String = "EvenFirmwareAccount(token=${if (token == null) "none" else "set"}, key=${if (signKey == null) "none" else "set"})"

    companion object Kind : ProviderKind<EvenFirmwareAccount>("even_account") {
        /** The only instance's id: one Even account per app. */
        const val DEFAULT_ID = "even"
        const val TOKEN = "token"
        const val SIGN_KEY = "sign_key"

        /** The shape of the recovered 2.4.1 key (docs/FIRMWARE-API.md §3): lower-case hex, used as text. */
        private val KEY_SHAPE = Regex("[0-9a-f]{64}")

        /** From what the user pasted (or the secret store holds): blanks are "not entered". */
        fun of(token: String?, signKey: String?): EvenFirmwareAccount =
            EvenFirmwareAccount(
                token?.trim()?.takeIf { it.isNotEmpty() },
                signKey?.trim()?.removeSurrounding("\"")?.trim()?.takeIf { it.isNotEmpty() },
            )
    }
}

/**
 * The Providers screen's form for [EvenFirmwareAccount]: two secret fields with the "how to get these" help.
 * Not marked [evenCloud]: the Even-cloud switch hides such providers while it is off, but D35 allows the firmware
 * check with the switch off after its own warning, and this provider never contacts anything.
 */
object EvenFirmwareAccountFactory : ProviderFactory<EvenFirmwareAccount, EvenFirmwareAccount> {
    override val kind: ProviderKind<EvenFirmwareAccount> = EvenFirmwareAccount
    override val id = EvenFirmwareAccount.DEFAULT_ID
    override val evenCloud = false

    /** Where the user is told to get the two values; the firmware screen points here. */
    const val HOW_TO: String =
        "Used only to check Even's servers for firmware, after a warning each time. " +
            "Signing key: run tools/re/extract_signing.sh from the NothingEven sources on your own copy of the Even " +
            "app (the script's first lines list the steps) and paste the 64-character key it prints. " +
            "Login token: the API-Auth token of your own signed-in Even app. This app cannot sign in to Even yet."

    override val schema = SettingsSchema(
        listOf(
            SettingField(
                EvenFirmwareAccount.TOKEN, SettingType.Secret, "Even login token", required = true,
                help = "The API-Auth token of your signed-in Even app; this app cannot sign in to Even yet",
            ),
            SettingField(
                EvenFirmwareAccount.SIGN_KEY, SettingType.Secret, "Firmware signing key", required = true,
                help = "64 characters printed by tools/re/extract_signing.sh from your own copy of the Even app",
            ),
        ),
    )

    override fun config(values: SettingValues): EvenFirmwareAccount =
        EvenFirmwareAccount.of(values.textOrNull(EvenFirmwareAccount.TOKEN), values.textOrNull(EvenFirmwareAccount.SIGN_KEY))

    override fun create(cfg: EvenFirmwareAccount, http: HttpFactory): EvenFirmwareAccount = cfg
}
