package net.prototux.nothingeven.ui.graph.live

import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.data.SecretStore
import net.prototux.nothingeven.ui.graph.AppSecret
import net.prototux.nothingeven.ui.graph.Outcome
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LiveAppSecretsTest {
    private class MapSecrets(val locked: Boolean = false) : SecretStore {
        val map = mutableMapOf<String, String>()
        override suspend fun get(key: String): String? = if (locked) throw IllegalStateException("locked") else map[key]
        override suspend fun put(key: String, value: String) {
            if (locked) throw IllegalStateException("keyring locked")
            map[key] = value
        }
        override suspend fun delete(key: String) {
            map.remove(key)
        }
    }

    @Test
    fun secretsAreStoredUnderTheFeaturesKeysAndOnlyTheirPresenceIsKnown() = runTest {
        val store = MapSecrets().apply { map["quicklist.caldav_password"] = "old" }
        val secrets = LiveAppSecrets(store)
        secrets.refresh()
        assertEquals(setOf(AppSecret.QuickListPassword), secrets.stored.value)

        assertTrue(secrets.set(AppSecret.NotesPassword, "pw") is Outcome.Ok)
        assertEquals("pw", store.map["notes.caldav_password"])
        secrets.set(AppSecret.QuickListPassword, null)
        assertEquals(setOf(AppSecret.NotesPassword), secrets.stored.value)
        assertFalse("quicklist.caldav_password" in store.map)
    }

    @Test
    fun aRefusingStoreFailsWithoutTheValue() = runTest {
        val secrets = LiveAppSecrets(MapSecrets(locked = true))
        secrets.refresh()
        assertTrue(secrets.stored.value.isEmpty(), "unreadable counts as absent")
        val r = secrets.set(AppSecret.NotesPassword, "s3cret")
        assertTrue(r is Outcome.Failed && "s3cret" !in r.detail, "$r")
    }
}
