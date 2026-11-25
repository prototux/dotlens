package net.prototux.nothingeven.device.g2.conversate

import g2.conversate.ConversateTagType
import net.prototux.nothingeven.core.device.conversate.CueKind

/**
 * [CueKind] -> `ConversateTagType`. 2.4.1 renumbered the enum (`conversate.proto`: QUESTION 2 -> 13, and 3/4,
 * PEOPLEWIKI/SUGGEST before, are now EXPRESSION/EXECUTION), so firmware that speaks the 2.3.2 schema gets the
 * old numbers (`PROTOCOL_NATIVE.md` §5: 0 NONE, 1 KNOWLEDGE, 2 QUESTION, 3 PEOPLEWIKI, 4 SUGGEST).
 *
 * Which 2.4.1 type draws best for suggest, people, fact checks and summaries is our reading of the names,
 * unverified on hardware (IDEA, PROFILE, VERIFICATION, GENERAL).
 */
internal object CueTags {
    fun v241(kind: CueKind): ConversateTagType = when (kind) {
        CueKind.Knowledge -> ConversateTagType.TAG_TYPE_KNOWLEDGE
        CueKind.Question -> ConversateTagType.TAG_TYPE_QUESTION
        CueKind.Suggest -> ConversateTagType.TAG_TYPE_IDEA
        CueKind.People -> ConversateTagType.TAG_TYPE_PROFILE
        CueKind.FactCheck -> ConversateTagType.TAG_TYPE_VERIFICATION
        CueKind.Summary -> ConversateTagType.TAG_TYPE_GENERAL
    }

    /** The 2.3.2 numbers, carried in the 2.4.1 enum whose entries now have other names. */
    fun legacy(kind: CueKind): ConversateTagType = ConversateTagType.fromValue(
        when (kind) {
            CueKind.Question -> LEGACY_QUESTION
            CueKind.People -> LEGACY_PEOPLE
            CueKind.Suggest -> LEGACY_SUGGEST
            // 2.3.2 has no fact-check or summary card: they show as knowledge cards.
            CueKind.Knowledge, CueKind.FactCheck, CueKind.Summary -> LEGACY_KNOWLEDGE
        },
    ) ?: ConversateTagType.TAG_TYPE_KNOWLEDGE

    private const val LEGACY_KNOWLEDGE = 1
    private const val LEGACY_QUESTION = 2
    private const val LEGACY_PEOPLE = 3
    private const val LEGACY_SUGGEST = 4
}
