package net.prototux.nothingeven.device.g2.surface

import g2.evenhub.CreateStartUpPageContainer
import g2.evenhub.EvenHub_Cmd_List
import g2.evenhub.ImageContainerProperty
import g2.evenhub.ImageRawDataUpdate
import g2.evenhub.ListContainerProperty
import g2.evenhub.List_ItemContainerProperty
import g2.evenhub.RebuildPageContainer
import g2.evenhub.TextContainerProperty
import g2.evenhub.evenhub_main_msg_ctx
import net.prototux.nothingeven.core.device.Container
import okio.ByteString.Companion.toByteString

/**
 * EvenHub page frames for every container kind (`G2_BLE_PROTOCOL.md` §5, §6.1, §6.5). The text-only launch,
 * text update and shutdown stay in [net.prototux.nothingeven.device.g2.protocol.HubMessages]. Inside launch and
 * rebuild the containers are grouped by kind (lists, texts, images); Wire writes them in field order, which is
 * that grouping (§5 "load-bearing").
 */
internal object HubPageMessages {
    /** `createStartUpPageContainer` (`f1=0`): the page and the app [token] (`widgetId`). */
    fun launch(msgId: Int, containers: List<Container>, token: Int): ByteArray =
        evenhub_main_msg_ctx(
            Cmd = EvenHub_Cmd_List.APP_REQUEST_CREATE_STARTUP_PAGE_PACKET,
            MagicRandom = msgId,
            CreateMessage = CreateStartUpPageContainer(
                ContainerTotalNum = containers.size,
                ListObject = containers.filterIsInstance<Container.ListBox>().map(::list),
                TextObject = containers.filterIsInstance<Container.Text>().map(::text),
                ImageObject = containers.filterIsInstance<Container.Image>().map(::image),
                widgetId = token,
            ),
        ).encode()

    /** `rebuildPageContainer` (`f1=7`): a new layout for the page that is up. */
    fun rebuild(msgId: Int, containers: List<Container>): ByteArray =
        evenhub_main_msg_ctx(
            Cmd = EvenHub_Cmd_List.APP_REQUEST_REBUILD_PAGE_PACKET,
            MagicRandom = msgId,
            RebuildContainer = RebuildPageContainer(
                ContainerTotalNum = containers.size,
                ListObject = containers.filterIsInstance<Container.ListBox>().map(::list),
                TextObject = containers.filterIsInstance<Container.Text>().map(::text),
                ImageObject = containers.filterIsInstance<Container.Image>().map(::image),
            ),
        ).encode()

    /**
     * `updateImageRawData` (`f1=3`), one chunk of a BMP. [session] is a per-push nonce the ack echoes (§6.5:
     * "set it to anything per push"); [total] is the whole BMP's size in every chunk. No compression field: the
     * firmware ignores it (§6.5).
     */
    fun imageChunk(msgId: Int, c: Container.Image, session: Int, total: Int, index: Int, chunk: ByteArray): ByteArray =
        evenhub_main_msg_ctx(
            Cmd = EvenHub_Cmd_List.APP_UPDATE_IMAGE_RAW_DATA_PACKET,
            MagicRandom = msgId,
            ImgRawMsg = ImageRawDataUpdate(
                ContainerID = c.id,
                ContainerName = c.name,
                MapSessionId = session,
                MapTotalSize = total,
                MapFragmentIndex = index,
                MapFragmentPacketSize = chunk.size,
                MapRawData = chunk.toByteString(),
            ),
        ).encode()

    private fun text(c: Container.Text) = TextContainerProperty(
        XPosition = c.rect.x,
        YPosition = c.rect.y,
        Width = c.rect.width,
        Height = c.rect.height,
        ContainerID = c.id,
        ContainerName = c.name,
        IsEventCapture = if (c.captureEvents) 1 else 0,
        Content = c.text,
    )

    /** The firmware draws the selection border itself (`isItemSelectBorderEn`, §6.4); item width 0 = automatic. */
    private fun list(c: Container.ListBox) = ListContainerProperty(
        XPosition = c.rect.x,
        YPosition = c.rect.y,
        Width = c.rect.width,
        Height = c.rect.height,
        ContainerID = c.id,
        ContainerName = c.name,
        ItemContainer = List_ItemContainerProperty(ItemCount = c.items.size, ItemWidth = 0, IsItemSelectBorderEn = 1, ItemName = c.items),
        IsEventCapture = if (c.captureEvents) 1 else 0,
    )

    private fun image(c: Container.Image) = ImageContainerProperty(
        XPosition = c.rect.x,
        YPosition = c.rect.y,
        Width = c.rect.width,
        Height = c.rect.height,
        ContainerID = c.id,
        ContainerName = c.name,
    )
}
