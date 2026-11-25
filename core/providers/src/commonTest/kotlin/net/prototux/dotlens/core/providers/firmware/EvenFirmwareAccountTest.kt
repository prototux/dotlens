package net.prototux.nothingeven.core.providers.firmware

import net.prototux.nothingeven.core.providers.BuildResult
import net.prototux.nothingeven.core.providers.MockHttp
import net.prototux.nothingeven.core.providers.builtinProviders
import net.prototux.nothingeven.core.providers.settings.SettingType
import net.prototux.nothingeven.core.providers.settings.SettingValue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** D46: the Even login token and signing key the firmware check needs, entered as a provider. */
class EvenFirmwareAccountTest {
    private val key = "0123456789abcdef".repeat(4)
    private val noRequests = MockHttp { error("the account provider sends nothing") }

    @Test
    fun bothValuesAreWriteOnlySecretsOfAProviderTheCloudSwitchDoesNotHide() {
        val f = EvenFirmwareAccountFactory
        assertEquals(listOf(EvenFirmwareAccount.TOKEN, EvenFirmwareAccount.SIGN_KEY), f.schema.fields.map { it.key })
        assertTrue(f.schema.fields.all { it.type == SettingType.Secret && it.required })
        assertTrue(f.schema.fields.single { it.key == EvenFirmwareAccount.SIGN_KEY }.help.orEmpty().contains("extract_signing.sh"))
        assertTrue("extract_signing.sh" in EvenFirmwareAccountFactory.HOW_TO)
        assertFalse(f.evenCloud, "D35 governs the firmware check, not the Even-cloud switch")
        assertNotNull(builtinProviders().find(EvenFirmwareAccount, EvenFirmwareAccount.DEFAULT_ID, evenCloudEnabled = false))
    }

    @Test
    fun aPastedKeyLosesTheScriptsQuotesAndBlanksCountAsMissing() {
        val built = EvenFirmwareAccountFactory.build(
            mapOf(EvenFirmwareAccount.TOKEN to SettingValue.Text("  tok-1 \n"), EvenFirmwareAccount.SIGN_KEY to SettingValue.Text(" \"$key\" ")),
            noRequests,
        )
        val account = assertIs<BuildResult.Built<EvenFirmwareAccount>>(built).provider
        assertEquals("tok-1", account.token)
        assertEquals(key, account.signKey)
        assertEquals(emptyList(), account.missing())
        assertNull(account.problem())
        assertFalse(key in account.toString() || "tok-1" in account.toString(), "never printed")

        val none = EvenFirmwareAccount.of(" ", null)
        assertEquals(listOf("your Even login token", "the firmware signing key"), none.missing())
        assertIs<BuildResult.Invalid>(EvenFirmwareAccountFactory.build(emptyMap(), noRequests), "the Providers form flags both")
    }

    @Test
    fun aKeyOfTheWrongShapeIsCaughtBeforeAnythingIsSent() {
        listOf(key.uppercase(), key.dropLast(1), "$key ff", "a7964f...b404").forEach { bad ->
            val problem = EvenFirmwareAccount.of("tok", bad).problem()
            assertNotNull(problem, bad)
            assertTrue("64 characters" in problem, problem)
        }
        assertNotNull(EvenFirmwareAccount.of("tok en", key).problem())
    }

    @Test
    fun theCredentialsCarryBothValues() {
        val hmac = Hmac { _, _ -> "c2ln" }
        val c = EvenFirmwareAccount.of("tok", key).credentials(hmac)
        assertEquals("tok", c.token())
        assertNotNull(c.signer())
        assertEquals(emptyList(), c.missing())
    }
}
