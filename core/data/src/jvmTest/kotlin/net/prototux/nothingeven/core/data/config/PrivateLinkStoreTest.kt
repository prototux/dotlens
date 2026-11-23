package net.prototux.nothingeven.core.data.config

import java.nio.file.Path
import kotlin.io.path.createTempDirectory
import kotlin.io.path.deleteRecursively
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.data.SecretKeys
import net.prototux.nothingeven.core.data.SecretStore
import net.prototux.nothingeven.core.data.SecretStoreUnavailableException

/** D55: private calendar and feed links live in the SecretStore; config.toml holds none, and nothing is lost on the way. */
@OptIn(kotlin.io.path.ExperimentalPathApi::class)
class PrivateLinkStoreTest {
    private val dir: Path = createTempDirectory("ne-links")
    private val file: Path = dir.resolve("config.toml")

    private val ics = "https://cloud.example/remote.php/dav/public-calendars/s3cr3tT0ken?export"
    private val feed = "https://news.example/feed?key=abc123"

    @AfterTest
    fun cleanup() {
        dir.deleteRecursively()
    }

    private class MapSecrets(val values: MutableMap<String, String> = mutableMapOf(), var readable: Boolean = true, var writable: Boolean = true) : SecretStore {
        override suspend fun get(key: String): String? = if (readable) values[key] else null
        override suspend fun read(key: String): String? = if (readable) values[key] else throw SecretStoreUnavailableException("locked")
        override suspend fun put(key: String, value: String) {
            if (!writable) throw SecretStoreUnavailableException("read-only")
            values[key] = value
        }
        override suspend fun delete(key: String) {
            if (!writable) throw SecretStoreUnavailableException("read-only")
            values.remove(key)
        }
    }

    private suspend fun open(secrets: SecretStore) = PrivateLinkStore.open(FileConfigStore.open(file), secrets)

    private fun withLinks(c: AppConfig = AppConfig()) = c.copy(
        calendar = c.calendar.copy(icsUrls = listOf(ics)),
        news = c.news.copy(feeds = listOf(feed)),
        providers = c.providers.copy(values = listOf("news.rss.feeds=[\"$feed\"]", "llm.openai.model=\"m\"")),
    )

    @Test
    fun linksAlreadyInTheFileMoveToTheSecretStoreAtStart() = runTest {
        file.writeText(ConfigToml.encode(withLinks()))
        val secrets = MapSecrets()
        val store = open(secrets)

        val onDisk = file.readText()
        assertFalse(ics in onDisk || feed in onDisk, onDisk)
        assertTrue("llm.openai.model" in onDisk, "other provider values stay")
        val held = assertNotNull(PrivateLinks.decode(secrets.values.getValue(SecretKeys.PRIVATE_LINKS)))
        assertEquals(listOf(ics), held.byPath[PrivateLinks.ICS])
        assertEquals(listOf(ics), store.config.value.calendar.icsUrls, "the app still sees them")
        assertEquals(listOf(feed), store.config.value.news.feeds)
        assertTrue("news.rss.feeds=[\"$feed\"]" in store.config.value.providers.values)
    }

    @Test
    fun anEditGoesToTheSecretStoreAndAStartReadsItBack() = runTest {
        val secrets = MapSecrets()
        val store = open(secrets)
        assertIs<ConfigUpdate.Saved>(store.update { withLinks(it) })
        assertFalse(ics in file.readText())

        val again = open(secrets)
        assertEquals(listOf(ics), again.config.value.calendar.icsUrls)
        assertEquals(listOf(feed), again.config.value.news.feeds)

        assertIs<ConfigUpdate.Saved>(again.update { it.copy(calendar = it.calendar.copy(icsUrls = emptyList())) })
        assertEquals(emptyList(), open(secrets).config.value.calendar.icsUrls, "a removed link stays removed")
    }

    @Test
    fun theDefaultFeedIsNotAUserLinkAndAnEmptiedListStaysEmpty() = runTest {
        val secrets = MapSecrets()
        val store = open(secrets)
        assertEquals(AppConfig().news.feeds, store.config.value.news.feeds)
        assertNull(secrets.values[SecretKeys.PRIVATE_LINKS], "nothing to move on a fresh install")

        store.update { it.copy(news = it.news.copy(feeds = emptyList())) }
        assertEquals(emptyList(), open(secrets).config.value.news.feeds)
    }

    @Test
    fun anUnreadableStoreKeepsTheLinksInTheFile() = runTest {
        file.writeText(ConfigToml.encode(withLinks()))
        val secrets = MapSecrets(readable = false)
        val store = open(secrets)
        assertNotNull(store.problem)
        assertTrue(ics in file.readText(), "not moved")
        assertEquals(listOf(ics), store.config.value.calendar.icsUrls)
        store.update { it.copy(ui = it.ui.copy(firstRunDone = true)) }
        assertTrue(ics in file.readText(), "an edit does not drop them either")
    }

    @Test
    fun aStoreThatRefusesWritesKeepsTheLinksInTheFile() = runTest {
        val secrets = MapSecrets(writable = false)
        val store = open(secrets)
        assertIs<ConfigUpdate.Saved>(store.update { withLinks(it) })
        assertTrue(ics in file.readText())
        assertNotNull(store.problem)
        assertEquals(listOf(ics), store.config.value.calendar.icsUrls)
    }

    @Test
    fun aBadLinkIsRefusedBeforeAnythingIsWritten() = runTest {
        val secrets = MapSecrets()
        val store = open(secrets)
        val r = store.update { it.copy(calendar = it.calendar.copy(icsUrls = listOf("not a url"))) }
        assertIs<ConfigUpdate.Invalid>(r)
        assertNull(secrets.values[SecretKeys.PRIVATE_LINKS])
    }
}
