package net.prototux.nothingeven.ui.glasses

import net.prototux.nothingeven.core.device.Hand
import net.prototux.nothingeven.core.device.InputSource
import net.prototux.nothingeven.core.device.ShortcutAction
import net.prototux.nothingeven.core.device.ShortcutConfig
import net.prototux.nothingeven.core.device.ShortcutPattern

data class ShortcutSlot(val source: InputSource, val pattern: ShortcutPattern)

/** Every gesture pattern on every source, each bound to one action (PLAN §4b "shortcut matrix"). */
data class ShortcutMatrix(val actions: Map<ShortcutSlot, ShortcutAction>, val dominantHand: Hand) {
    fun action(slot: ShortcutSlot): ShortcutAction = actions[slot] ?: ShortcutAction.None

    fun with(slot: ShortcutSlot, action: ShortcutAction): ShortcutMatrix = copy(actions = actions + (slot to action))

    /** One config per slot, in [SLOTS] order, all with the same dominant hand. */
    fun toConfigs(): List<ShortcutConfig> =
        SLOTS.map { ShortcutConfig(it.source, it.pattern, action(it), dominantHand) }

    companion object {
        val SLOTS: List<ShortcutSlot> =
            InputSource.entries.flatMap { source -> ShortcutPattern.entries.map { ShortcutSlot(source, it) } }

        /** Unset slots are [ShortcutAction.None]; the dominant hand comes from the first config (default right). */
        fun from(configs: List<ShortcutConfig>): ShortcutMatrix = ShortcutMatrix(
            actions = configs.associate { ShortcutSlot(it.source, it.pattern) to it.action },
            dominantHand = configs.firstOrNull()?.dominantHand ?: Hand.Right,
        )
    }
}
