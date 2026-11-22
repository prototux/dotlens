package net.prototux.nothingeven.core.features.conversate

import net.prototux.nothingeven.core.device.conversate.CueKind

/**
 * The model prompts. The cue prompts are ported from evenapp v1 `python/eveng2/native/conversate.py`
 * (`CUE_PROMPTS`, `CUE_FORMAT`: one prompt per kind, the engine already decided that and which, so the model
 * answers one narrow question); the summary prompt is v1's `ConversateCfg.summary_prompt`. Fact checks,
 * mid-session summaries, the glasses' closing card and the insights are ours.
 */
object Prompts {
    val CUE: Map<CueKind, String> = mapOf(
        CueKind.Knowledge to "Explain in at most 30 words the term, number or fact the speaker just referred to, so the wearer " +
            "can follow the conversation. Say ONLY {} if there is nothing worth explaining.",
        CueKind.Question to "The speaker just asked something. Give the wearer a short, precise answer they can use, at most " +
            "30 words. Say ONLY {} if you cannot answer.",
        CueKind.Suggest to "Somebody paused, waiting for the wearer to answer. Suggest in at most 25 words what to say next. " +
            "Say ONLY {} if the moment has passed.",
        CueKind.People to "Say in at most 25 words who the named person or company is, and why they matter in this " +
            "conversation. Say ONLY {} if you do not know them.",
        CueKind.FactCheck to "The speaker just stated a fact, number or date. Say in at most 30 words whether it is right and " +
            "what the correct value is. Say ONLY {} if you cannot tell.",
    )

    const val CUE_FORMAT = """Reply with compact JSON only: {"title": "2-5 words", "text": "..."}."""

    const val CUE_SOURCES = """When you used numbered notes below, add "sources": [their numbers]."""

    const val SUMMARY = "Summarize this conversation: key points, decisions and action items. Plain text."

    const val MID_SUMMARY = "Summarize in at most 60 words what this part of a conversation was about. Plain text."

    const val CLOSING = "Summarize this conversation in at most 25 words for a small screen. Plain text."

    const val INSIGHTS = "Read this conversation transcript. Reply with compact JSON only: " +
        """{"topics": ["2-5 words", ...], "questions": ["each question that was asked", ...], """ +
        """"action_items": [{"text": "what to do", "owner": "who, if said", "due": "when, if said"}, ...]}. """ +
        "Use empty lists when there is nothing."
}
