package net.prototux.nothingeven.device.g2.surface

import g2.evenhub.EvenHub_Cmd_List
import g2.evenhub.EvenHub_ErrorCode_List
import g2.evenhub.ResponseImageRawDataCmd
import g2.evenhub.evenhub_main_msg_ctx
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.Container
import net.prototux.nothingeven.core.device.ForwardedInput
import net.prototux.nothingeven.core.device.GestureKind
import net.prototux.nothingeven.core.device.GlassesEvent
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.OpenResult
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.Rect
import net.prototux.nothingeven.core.device.SurfaceSpec
import net.prototux.nothingeven.core.device.surface.Gray4Canvas
import net.prototux.nothingeven.core.link.FramePurpose
import net.prototux.nothingeven.core.link.LinkMode
import net.prototux.nothingeven.device.g2.FakeTransport
import net.prototux.nothingeven.device.g2.link.StepOutcome
import net.prototux.nothingeven.device.g2.navigate.Bmp4
import net.prototux.nothingeven.device.g2.protocol.ServiceTable
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration

class EvenHubSurfaceTest {
    private val transport = FakeTransport()
    private val events = MutableSharedFlow<GlassesEvent>()
    private val modes = mutableListOf<LinkMode>()
    private val pages = EvenHubPages(transport, Duration.INFINITE, events, onMode = { modes += it })

    private val status = Container.Text(1, "status", Rect(0, 0, 576, 40), "hello", captureEvents = true)
    private val list = Container.ListBox(2, "menu", Rect(0, 40, 200, 100), listOf("a", "b"))
    private val picture = Container.Image(3, "court", Rect(200, 40, 288, 144))
    private val spec = SurfaceSpec("demo", listOf(status, list, picture), appToken = 10500)

    private suspend fun open(): EvenHubSurface = assertIs<EvenHubSurface>(assertIs<OpenResult.Opened>(pages.open(spec)).surface)

    private fun hub(i: Int) = evenhub_main_msg_ctx.ADAPTER.decode(transport.sent[i].payload)

    @Test
    fun openingLaunchesThePageWithItsTokenAndPutsTheLinkInHubMode() = runTest {
        open()
        val launch = assertNotNull(hub(0).CreateMessage)
        assertEquals(EvenHub_Cmd_List.APP_REQUEST_CREATE_STARTUP_PAGE_PACKET, hub(0).Cmd)
        assertEquals(10500, launch.widgetId)
        assertEquals(3, launch.ContainerTotalNum)
        assertEquals(listOf("hello"), launch.TextObject.map { it.Content })
        assertEquals(1, launch.TextObject.single().IsEventCapture)
        assertEquals(listOf("a", "b"), launch.ListObject.single().ItemContainer?.ItemName)
        assertEquals(288, launch.ImageObject.single().Width)
        assertEquals(ServiceTable.EVENHUB, transport.sent[0].request.sid)
        assertEquals(Lens.Right, transport.sent[0].request.lens)
        assertEquals(listOf(LinkMode.Hub), modes)
        assertTrue(pages.pageUp)
    }

    @Test
    fun aPageTheG2CannotPaintIsRefusedBeforeAnythingIsSent() = runTest {
        val noText = SurfaceSpec("bad", listOf(Container.Image(1, "img", Rect(0, 0, 400, 200), captureEvents = true)))
        val r = assertIs<OpenResult.Failed>(pages.open(noText)).result
        val why = assertIs<PortResult.Rejected>(r).detail
        assertTrue("needs a text container" in why, why)
        assertTrue("at most 288x144" in why, why)
        assertTrue("image 1 cannot receive input" in why, why)
        assertTrue(transport.sent.isEmpty())
    }

    @Test
    fun anImageGoesOutAsABmpInAckedChunksOfAtMost4096Bytes() = runTest {
        val surface = open()
        val canvas = Gray4Canvas(288, 144).apply { fillRect(10, 10, 20, 30, 15) }
        assertEquals(PortResult.Ok, surface.image(3, canvas.packed()))
        val chunks = (1 until transport.sent.size).map { assertNotNull(hub(it).ImgRawMsg) }
        val bmpSize = Bmp4.size(288, 144)
        assertEquals((bmpSize + 4095) / 4096, chunks.size)
        assertTrue(chunks.all { it.MapRawData.size <= 4096 && it.MapTotalSize == bmpSize && it.ContainerID == 3 && it.ContainerName == "court" })
        assertEquals(chunks.indices.toList(), chunks.map { it.MapFragmentIndex })
        assertEquals(1, chunks.map { it.MapSessionId }.distinct().size)
        val bmp = chunks.fold(ByteArray(0)) { acc, c -> acc + c.MapRawData.toByteArray() }
        val decoded = assertNotNull(Bmp4.decode(bmp))
        assertEquals(15, decoded[10, 10])
        assertEquals(0, decoded[9, 10])
        assertEquals(15, decoded[29, 39])
    }

    @Test
    fun aRefusedChunkEndsTheImage() = runTest {
        val surface = open()
        transport.respond = { s ->
            if (evenhub_main_msg_ctx.ADAPTER.decode(s.payload).ImgRawMsg?.MapFragmentIndex == 1) {
                FakeTransport.reply(
                    ServiceTable.EVENHUB,
                    evenhub_main_msg_ctx(
                        Cmd = EvenHub_Cmd_List.OS_RESPONSE_IMAGE_RAW_DATA_PACKET,
                        MagicRandom = s.msgId,
                        ImgResCmd = ResponseImageRawDataCmd(ErrorCode = EvenHub_ErrorCode_List.APP_REQUEST_UPGRADE_IMAGE_RAW_DATA_FAILED),
                    ).encode(),
                )
            } else {
                FakeTransport.ack(s)
            }
        }
        val r = surface.image(3, Gray4Canvas(288, 144).packed())
        assertEquals(EvenHub_ErrorCode_List.APP_REQUEST_UPGRADE_IMAGE_RAW_DATA_FAILED.value, assertIs<PortResult.Rejected>(r).code)
        assertEquals(listOf(0, 1), (1 until transport.sent.size).map { hub(it).ImgRawMsg?.MapFragmentIndex })
    }

    @Test
    fun callsForAContainerOfTheWrongKindOrSizeAreRefused() = runTest {
        val surface = open()
        assertIs<PortResult.Rejected>(surface.text(3, "not a text"))
        assertIs<PortResult.Rejected>(surface.image(1, ByteArray(10)))
        assertIs<PortResult.Rejected>(surface.image(3, ByteArray(10)))
        assertEquals(1, transport.sent.size)
    }

    @Test
    fun aTextUpdateReplacesTheContentAndBecomesTheProbe() = runTest {
        val surface = open()
        assertEquals(PortResult.Ok, surface.text(1, "12:00"))
        val upgrade = assertNotNull(hub(1).TextUpgrade)
        assertEquals(1 to "12:00", upgrade.ContainerID to upgrade.Content)
        val probe = assertNotNull(pages.probe())
        assertEquals(FramePurpose.Probe, probe.purpose)
        assertEquals("12:00", evenhub_main_msg_ctx.ADAPTER.decode(probe.build(7)).TextUpgrade?.Content)
    }

    @Test
    fun aReviveLaysOutTheNewestPageAndItsImagesAgain() = runTest {
        val surface = open()
        surface.text(1, "latest")
        surface.image(3, Gray4Canvas(288, 144).packed())
        transport.sent.clear()
        assertEquals(StepOutcome.Passed, pages.reviveLayout(Lens.Right))
        assertEquals(listOf("latest"), assertNotNull(hub(0).CreateMessage).TextObject.map { it.Content })
        assertTrue((1 until transport.sent.size).all { hub(it).ImgRawMsg != null && transport.sent[it].request.purpose == FramePurpose.Init })
        assertIs<StepOutcome.Skipped>(pages.reviveLayout(Lens.Left))
    }

    @Test
    fun aLayoutRebuildsThePage() = runTest {
        val surface = open()
        val two = listOf(status, Container.Text(4, "body", Rect(0, 40, 576, 248), "more"))
        assertEquals(PortResult.Ok, surface.layout(two))
        val rebuild = assertNotNull(hub(1).RebuildContainer)
        assertEquals(2, rebuild.ContainerTotalNum)
        assertEquals(PortResult.Ok, surface.text(4, "body text"))
        assertIs<PortResult.Rejected>(surface.image(3, Gray4Canvas(288, 144).packed()))
    }

    @Test
    fun inputIsRelayedUntilTheGlassesCloseThePageAndThenEndsWithSystemExit() = runTest {
        val surface = open()
        val got = async(start = CoroutineStart.UNDISPATCHED) { surface.input.toList() }
        runCurrent()
        events.emit(ForwardedInput.TextEvent(1, GestureKind.ScrollTop))
        events.emit(GlassesEvent.Wear(true))
        events.emit(ForwardedInput.Click)
        pages.pageClosed()
        runCurrent()
        events.emit(ForwardedInput.DoubleClick)
        assertEquals(listOf(ForwardedInput.TextEvent(1, GestureKind.ScrollTop), ForwardedInput.Click, ForwardedInput.SystemExit), got.await())
        assertIs<PortResult.Rejected>(surface.text(1, "late"))
        assertNull(pages.probe())
    }

    @Test
    fun closingShutsThePageDownAndReturnsTheLinkToNativeMode() = runTest {
        val surface = open()
        val got = async(start = CoroutineStart.UNDISPATCHED) { surface.input.toList() }
        assertEquals(PortResult.Ok, surface.close())
        assertEquals(EvenHub_Cmd_List.APP_REQUEST_SHUTDOWN_PAGE_PACKET, hub(1).Cmd)
        assertEquals(listOf(LinkMode.Hub, LinkMode.Native), modes)
        assertEquals(emptyList<ForwardedInput>(), got.await())
        assertEquals(PortResult.Ok, surface.close())
        assertEquals(2, transport.sent.size)
    }

    @Test
    fun openingASecondPageClosesTheFirst() = runTest {
        val first = open()
        val second = open()
        assertEquals(EvenHub_Cmd_List.APP_REQUEST_SHUTDOWN_PAGE_PACKET, hub(1).Cmd)
        assertIs<PortResult.Rejected>(first.text(1, "old"))
        assertEquals(PortResult.Ok, second.text(1, "new"))
        assertEquals(listOf(LinkMode.Hub, LinkMode.Native, LinkMode.Hub), modes)
    }

    @Test
    fun theRelayoutStepServesWhicheverPortOwnsThePage() = runTest {
        val calls = mutableListOf<String>()
        val step = firstThatApplies(
            { calls += "surface"; StepOutcome.Skipped("no surface page up") },
            { calls += "text"; StepOutcome.Passed },
        )
        assertEquals(StepOutcome.Passed, step(Lens.Right))
        assertEquals(listOf("surface", "text"), calls)
    }

    @Test
    fun theImageBytesUnpackTheHighNibbleFirst() {
        val c = Container.Image(1, "i", Rect(0, 0, 3, 1))
        val bmp = assertNotNull(HubImages.bmp(c, byteArrayOf(0xF1.toByte(), 0x70)))
        val img = assertNotNull(Bmp4.decode(bmp))
        assertContentEquals(byteArrayOf(15, 1, 7), img.levels)
    }
}
