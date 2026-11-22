package net.prototux.nothingeven.device.g2.protocol

import g2.evenhub.CreateStartUpPageContainer
import g2.evenhub.EvenHub_Cmd_List
import g2.evenhub.HeartBeatPacket
import g2.evenhub.OsEventTypeList
import g2.evenhub.SendDeviceEvent
import g2.evenhub.ShutDownContaniner
import g2.evenhub.TextContainerProperty
import g2.evenhub.TextContainerUpgrade
import g2.evenhub.evenhub_main_msg_ctx
import net.prototux.nothingeven.core.device.ForwardedInput
import net.prototux.nothingeven.core.device.GestureKind

/** EvenHub (SID 224): phone-drawn pages (`G2_BLE_PROTOCOL.md` §5). */
object HubMessages {
    /** Display size the containers are laid out in (§7; v1 renderer). */
    const val WIDTH = 576
    const val HEIGHT = 288

    /**
     * App token in the launch frame (`f3.f5`). Installed Hub apps have stable tokens; the g2cap demo used
     * 10000 (§4.1). Whether the firmware checks the token is unverified on hardware.
     */
    const val APP_TOKEN = 10000

    /** `shutDownPageContainer` exit modes (§13.4). */
    const val EXIT_NOW = 0
    const val EXIT_CONFIRM = 1

    /** `e0-20 f1=12` keepalive, `08 0c 10 id 72 00`, every 5 s while a page is up (§9). Acked by `f1=13`. */
    fun keepalive(msgId: Int): ByteArray =
        evenhub_main_msg_ctx(
            Cmd = EvenHub_Cmd_List.APP_REQUEST_HEARTBEAT_PACKET,
            MagicRandom = msgId,
            HeartPacketCmd = HeartBeatPacket(),
        ).encode()

    /** A full-screen text container that captures events (exactly one capturing container per page, §7). */
    fun fullScreenText(id: Int, name: String, text: String): TextContainerProperty =
        TextContainerProperty(
            XPosition = 0,
            YPosition = 0,
            Width = WIDTH,
            Height = HEIGHT,
            ContainerID = id,
            ContainerName = name,
            IsEventCapture = 1,
            Content = text,
        )

    /** `createStartUpPageContainer` (`f1=0`). Every page needs a text region (§7.1). */
    fun launch(msgId: Int, texts: List<TextContainerProperty>, token: Int = APP_TOKEN): ByteArray {
        require(texts.isNotEmpty()) { "a page needs at least one text container" }
        require(texts.size <= MAX_TEXT_CONTAINERS) { "at most $MAX_TEXT_CONTAINERS text containers" }
        return evenhub_main_msg_ctx(
            Cmd = EvenHub_Cmd_List.APP_REQUEST_CREATE_STARTUP_PAGE_PACKET,
            MagicRandom = msgId,
            CreateMessage = CreateStartUpPageContainer(
                ContainerTotalNum = texts.size,
                TextObject = texts,
                widgetId = token,
            ),
        ).encode()
    }

    /** `textContainerUpgrade` (`f1=5`), whole-content replace. */
    fun textUpdate(msgId: Int, id: Int, name: String, text: String): ByteArray =
        evenhub_main_msg_ctx(
            Cmd = EvenHub_Cmd_List.APP_UPDATE_TEXT_DATA_PACKET,
            MagicRandom = msgId,
            TextUpgrade = TextContainerUpgrade(ContainerID = id, ContainerName = name, Content = text),
        ).encode()

    /** `shutDownPageContainer` (`f1=9`). */
    fun shutdown(msgId: Int, exitMode: Int = EXIT_NOW): ByteArray =
        evenhub_main_msg_ctx(
            Cmd = EvenHub_Cmd_List.APP_REQUEST_SHUTDOWN_PAGE_PACKET,
            MagicRandom = msgId,
            ShutDownCmd = ShutDownContaniner(exitMode = exitMode),
        ).encode()

    /** Maps an `e0-01 f1=2` input event to [ForwardedInput] (§6.6); null when it carries no event. */
    fun input(event: SendDeviceEvent): ForwardedInput? {
        event.ListEvent?.let { return ForwardedInput.ListSelect(it.ContainerID, it.CurrentSelectItemIndex) }
        event.TextEvent?.let { text ->
            val gesture = gestureOf(text.EventType) ?: return ForwardedInput.Other(text.EventType.value)
            return ForwardedInput.TextEvent(text.ContainerID, gesture)
        }
        val sys = event.SysEvent ?: return null
        return when (sys.EventType) {
            OsEventTypeList.CLICK_EVENT -> ForwardedInput.Click
            OsEventTypeList.SCROLL_TOP_EVENT -> ForwardedInput.ScrollTop
            OsEventTypeList.SCROLL_BOTTOM_EVENT -> ForwardedInput.ScrollBottom
            OsEventTypeList.DOUBLE_CLICK_EVENT -> ForwardedInput.DoubleClick
            OsEventTypeList.FOREGROUND_ENTER_EVENT -> ForwardedInput.FgEnter
            OsEventTypeList.FOREGROUND_EXIT_EVENT -> ForwardedInput.FgExit
            OsEventTypeList.SYSTEM_EXIT_EVENT -> ForwardedInput.SystemExit
            else -> ForwardedInput.Other(sys.EventType.value)
        }
    }

    private fun gestureOf(type: OsEventTypeList): GestureKind? = when (type) {
        OsEventTypeList.CLICK_EVENT -> GestureKind.Click
        OsEventTypeList.SCROLL_TOP_EVENT -> GestureKind.ScrollTop
        OsEventTypeList.SCROLL_BOTTOM_EVENT -> GestureKind.ScrollBottom
        OsEventTypeList.DOUBLE_CLICK_EVENT -> GestureKind.DoubleClick
        else -> null
    }

    /** SDK caps (§7.3). */
    const val MAX_TEXT_CONTAINERS = 8
}
