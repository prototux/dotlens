package net.prototux.nothingeven.core.data.config

import net.prototux.nothingeven.core.data.config.conversate.ConversateConfig
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ConversateConfigTest {
    @Test
    fun theSectionRoundTripsAndAFileWithoutItGetsTheDefaults() {
        val custom = AppConfig(
            conversate = ConversateConfig(decisionModel = "laya", minWords = 8, maxCuesPerMin = 4.0, pauseAskS = 1.5, language = "fr"),
        )
        assertEquals(ConfigDecode.Ok(custom), ConfigToml.decode(ConfigToml.encode(custom)))
        val old = assertIs<ConfigDecode.Ok>(ConfigToml.decode("schema_version = 2\n\n[display]\nbrightness = 40\n"))
        assertEquals(ConversateConfig(), old.config.conversate)
        assertTrue("[conversate]" in ConfigToml.encode(AppConfig()))
    }

    @Test
    fun badValuesAreNamedByKey() {
        val bad = AppConfig(conversate = ConversateConfig(decisionModel = "gpt", decisionDeadlineMs = 5, summaryEveryS = 30, minWords = -1))
        val keys = bad.conversate.problems().map { it.substringBefore(':') }
        assertEquals(
            listOf("conversate.decision_model", "conversate.decision_deadline_ms", "conversate.summary_every_s", "conversate.min_words"),
            keys,
        )
        assertTrue(bad.problems().containsAll(bad.conversate.problems()), "AppConfig.problems() includes the section")
        assertEquals(emptyList(), ConversateConfig().problems())
    }
}
