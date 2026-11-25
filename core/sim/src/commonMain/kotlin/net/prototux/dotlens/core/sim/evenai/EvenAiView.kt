package net.prototux.nothingeven.core.sim.evenai

/** Which Even AI schema the simulated firmware speaks: 2.3.2 answers HOME/HISTORY with COMM_RSP NOT_SUPPORT. */
enum class EvenAiSchema { V232, V241 }

/** The native popup's state as the firmware draws it (`PROTOCOL_NATIVE.md` §1.4). */
enum class PopupState {
    Closed,

    /** WAKE_UP sent; the phone has ~3 s to answer ENTER. */
    Woken,

    /** ENTER received: listening, then the question and answer. */
    Open,

    /** ANALYSE received: the thinking animation until the answer comes. */
    Thinking,
}

/** A skill card as drawn; [kind] is `action`, `itemList`, `value`, `feature` or `skill` (2.3.2 / plain). */
data class SimCard(
    val kind: String,
    val instance: Int,
    val skillId: Int,
    val title: String,
    val options: List<Pair<Int, String>> = emptyList(),
    val items: List<String> = emptyList(),
    val value: Int? = null,
    val feature: Int? = null,
)

data class SimHome(val greeting: String, val suggestions: List<Pair<Int, String>>)

/** What the phone answered to one history page request. */
data class SimHistoryPage(
    val requestId: Int,
    val items: List<SimHistoryItem>,
    val ended: Boolean = false,
    val hasOlder: Boolean = false,
    val hasNewer: Boolean = false,
    val failed: Boolean = false,
)

/** A topic (id, anchor, title) or a record (id, ask or reply text). */
sealed interface SimHistoryItem {
    data class Topic(val id: Long, val anchor: Long, val title: String, val records: Int) : SimHistoryItem
    data class Record(val id: Long, val turn: Long, val question: Boolean, val text: String) : SimHistoryItem
}

data class SimAiConfig(val wakeWord: Boolean, val streamSpeed: Int, val autoExitS: Int)

/** Everything the simulated Even AI holds and shows; tests assert on it. [problems] lists broken firmware rules. */
data class EvenAiView(
    val state: PopupState = PopupState.Closed,
    val sessionId: Int = 0,
    val question: String = "",
    val answer: String = "",
    val answerDone: Boolean = false,
    val replyPackets: Int = 0,
    /** The largest REPLY text and the shortest gap between two REPLY packets, for the pacing checks. */
    val largestReply: Int = 0,
    val shortestReplyGapMs: Long? = null,
    val turnIds: List<Long> = emptyList(),
    val prompt: Int? = null,
    val card: SimCard? = null,
    val home: SimHome? = null,
    val config: SimAiConfig? = null,
    val heartbeats: Int = 0,
    val history: List<SimHistoryPage> = emptyList(),
    val topics: Map<Long, SimHistoryItem.Topic> = emptyMap(),
    /** Times the firmware closed the popup itself (wake not answered, heartbeat lost, auto exit). */
    val firmwareExits: Int = 0,
    val problems: List<String> = emptyList(),
)
