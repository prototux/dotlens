package net.prototux.nothingeven.core.sim.conversate

/** What the glasses' Conversate screen shows (`PROTOCOL_NATIVE.md` §5, v1 docs/CONVERSATE.md §2). */
enum class ConversateScreen {
    Closed,

    /** The prep-note picker, after PREP_NOTE_LIST. */
    Picker,

    /** CONTROL START came with a note whose packets are still arriving. */
    Starting,

    Running,
    Paused,
}

/** `ConversateSettings` as the firmware received it. */
data class SimConversateSettings(val aiCue: Boolean, val transcribe: Boolean, val autoPop: Boolean, val useAudio: Boolean, val cueDurationS: Int)

/** A cue card; [shownAtMs] null while it waits for the wearer (auto-pop off). [type] is the raw `ConversateTagType`. */
data class SimCue(val tagId: Int, val type: Int, val title: String, val text: String, val shownAtMs: Long? = null)

/** One TAG_TRACKING_DATA the glasses pushed. */
data class SimTracking(val tagId: Int, val openType: Int, val closeType: Int, val durationMs: Long)

/** The 2.4.1 menu config sent with the note list. */
data class SimConversateMenu(val transcribe: Boolean, val aiCue: Boolean, val languages: List<Pair<String, String>>, val current: String)

/** Everything the simulated Conversate holds and shows; tests assert on it. [problems] lists broken firmware rules. */
data class ConversateView(
    val screen: ConversateScreen = ConversateScreen.Closed,
    val settings: SimConversateSettings? = null,
    val notes: List<Pair<Int, String>> = emptyList(),
    val menu: SimConversateMenu? = null,
    val noteTitle: String? = null,
    val noteText: String = "",
    val notePackets: Int = 0,
    /** The growing caption line (end flag 0). */
    val caption: String = "",
    /** Committed caption lines (end flag 1). */
    val lines: List<String> = emptyList(),
    /** The card on screen or waiting to be opened. */
    val cue: SimCue? = null,
    /** Every card received, in order. */
    val cues: List<SimCue> = emptyList(),
    val tracking: List<SimTracking> = emptyList(),
    val heartbeats: Int = 0,
    /** INTERFACE_SWITCH answers: error code, transcribe, aiCue. */
    val interfaceAnswers: List<Triple<Int, Boolean, Boolean>> = emptyList(),
    /** LANG_SWITCH answers: error code. */
    val languageAnswers: List<Int> = emptyList(),
    /** Times the firmware closed the session itself (idle timeout). */
    val firmwareCloses: Int = 0,
    val problems: List<String> = emptyList(),
)
