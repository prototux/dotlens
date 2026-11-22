package net.prototux.nothingeven.core.sim

import net.prototux.nothingeven.core.device.ForwardedInput
import net.prototux.nothingeven.core.device.GestureKind
import net.prototux.nothingeven.core.device.InputSource

/**
 * Builds the `e0-01` input frame body (`G2_BLE_PROTOCOL.md` §6.6; `EvenHub.proto` `SendDeviceEvent`):
 * `{f1=2, f2=magic, f13={f1=list | f2=text | f3=sys}}`. Zero values are omitted, as proto3 does on the
 * wire ("f1 omitted => CLICK"). Only system events carry a source (§6.6).
 */
internal object InputEncoder {
    fun encode(event: ForwardedInput, source: InputSource?, magic: Int, page: HubPage?): ByteArray {
        val dev = PbWriter()
        when (event) {
            is ForwardedInput.ListSelect -> {
                val list = page?.containers?.get(event.container) as? HubContainer.ListBox
                dev.msg(LIST_EVENT, PbWriter().apply {
                    nonZero(1, event.container)
                    list?.let { string(2, it.name) }
                    list?.items?.getOrNull(event.index)?.let { string(3, it) }
                    nonZero(4, event.index)
                })
            }
            is ForwardedInput.TextEvent -> dev.msg(TEXT_EVENT, PbWriter().apply {
                nonZero(1, event.container)
                page?.containers?.get(event.container)?.let { string(2, it.name) }
                nonZero(3, gestureCode(event.gesture))
            })
            else -> dev.msg(SYS_EVENT, PbWriter().apply {
                nonZero(1, sysCode(event))
                source?.let { nonZero(2, sourceCode(it)) }
                if (event == ForwardedInput.SystemExit) varint(4, EXIT_REASON_CONFIRMED)
            })
        }
        return PbWriter().varint(1, CMD_NOTIFY_EVENT).varint(2, magic).msg(DEV_EVENT, dev).toByteArray()
    }

    /** `OsEventTypeList` codes, confirmed by breadcrumb in §6.6. */
    private fun sysCode(e: ForwardedInput): Int = when (e) {
        ForwardedInput.Click -> 0
        ForwardedInput.ScrollTop -> 1
        ForwardedInput.ScrollBottom -> 2
        ForwardedInput.DoubleClick -> 3
        ForwardedInput.FgEnter -> 4
        ForwardedInput.FgExit -> 5
        ForwardedInput.SystemExit -> 7
        is ForwardedInput.Other -> e.code
        is ForwardedInput.ListSelect, is ForwardedInput.TextEvent -> error("not a system event: $e")
    }

    private fun gestureCode(g: GestureKind): Int = when (g) {
        GestureKind.Click -> 0
        GestureKind.ScrollTop -> 1
        GestureKind.ScrollBottom -> 2
        GestureKind.DoubleClick -> 3
    }

    /** `EventSourceType` (EvenHub.proto): 1 right temple, 2 ring, 3 left temple. */
    private fun sourceCode(s: InputSource): Int = when (s) {
        InputSource.RightTouchpad -> 1
        InputSource.Ring -> 2
        InputSource.LeftTouchpad -> 3
    }

    private fun PbWriter.nonZero(field: Int, value: Int) {
        if (value != 0) varint(field, value)
    }

    private const val CMD_NOTIFY_EVENT = 2
    private const val DEV_EVENT = 13
    private const val LIST_EVENT = 1
    private const val TEXT_EVENT = 2
    private const val SYS_EVENT = 3

    /** §6.9: the confirm-layer exit arrived as `{f1=7 f4=1}`. */
    private const val EXIT_REASON_CONFIRMED = 1
}
