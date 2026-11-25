package net.prototux.nothingeven.ui.model

/**
 * Who decides which moments of a conversation get a cue card (PLAN §5 P5: rules -> Laya -> Jev). Every one of
 * them only gates; the cue text always comes from the user's LLM.
 */
enum class DecisionBackendId(override val config: String, val label: String, val help: String, val leavesDevice: Boolean) : ConfigValue {
    Rules("rules", "Rules", "The built-in rule engine (ported from evenapp v1): no server, always available", false),
    Laya("laya", "Laya", "Your Laya server (laya-serve, /v1/systemone) answers typed questions per transcript window", false),
    Jev("jev", "Jev", "Jev's hosted API (TypeSafe AI): transcript windows leave your network", true),
}

/** The Laya and Jev servers are `decision` providers (Providers forms); only the pick is here. */
data class ConversateSettings(
    val decision: DecisionBackendId = DecisionBackendId.Rules,
    /** Cue cards on (v1 `insights`; captions run either way). */
    val insights: Boolean = true,
    /** Action items found after a session go to QuickList. */
    val actionItemsToQuickList: Boolean = true,
    /** How long a cue card stays on the glasses (v1 `cue_seconds`). */
    val cueSeconds: Int = 10,
    /** Hard cap on interruptions (v1 `max_cues_per_min`). */
    val maxCuesPerMinute: Double = 2.0,
    /** Words in one utterance that alone justify a cue (v1 `min_words`). */
    val minWords: Int = 12,
) {
    companion object {
        // v1 defaults and the "quieter / more aggressive" values of evenapp v1 docs/CONVERSATE.md §5.7.
        val CUE_SECONDS = listOf(5, 10, 15, 20, 30)
        val CUES_PER_MINUTE = listOf(1.0, 2.0, 3.0, 4.0)
        val MIN_WORDS = listOf(8, 12, 16, 20)

        /**
         * Laya serves without auth unless `LAYA_API_KEY` is set (research jev_laya.md §1b), so PLAN §5 P5 asks for
         * a loopback bind or a key. Null when the URL is loopback, a key is stored, or nothing is set.
         */
        fun layaExposure(url: String, keyStored: Boolean): String? {
            val host = hostOf(url) ?: return null
            if (keyStored || host in LOOPBACK) return null
            return "Laya on $host answers anyone who can reach it: set LAYA_API_KEY on the server and store it here, or bind it to localhost"
        }

        private val LOOPBACK = setOf("localhost", "127.0.0.1", "::1", "[::1]")

        private fun hostOf(url: String): String? {
            val u = url.trim()
            if (u.isEmpty()) return null
            val authority = u.substringAfter("://").substringBefore('/').substringBefore('?').substringAfterLast('@')
            val host = if (authority.startsWith('[')) authority.substringBefore(']') + "]" else authority.substringBefore(':')
            return host.lowercase().takeIf { it.isNotEmpty() }
        }
    }
}
