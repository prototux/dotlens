package net.prototux.nothingeven.core.device

import kotlinx.coroutines.flow.Flow

data class SurfaceSize(val width: Int, val height: Int)

data class Rect(val x: Int, val y: Int, val width: Int, val height: Int)

/**
 * A region of a phone-drawn page. [captureEvents] marks the one container that receives input; the
 * device's limits (G2: <= 4 images, <= 8 texts, <= 12 total, exactly one capture, `G2_BLE_PROTOCOL.md` §7)
 * are checked by the driver, which answers [PortResult.Rejected] instead of sending a page that will not paint.
 */
sealed interface Container {
    val id: Int
    val name: String
    val rect: Rect
    val captureEvents: Boolean

    data class Text(
        override val id: Int,
        override val name: String,
        override val rect: Rect,
        val text: String,
        override val captureEvents: Boolean = false,
    ) : Container

    data class ListBox(
        override val id: Int,
        override val name: String,
        override val rect: Rect,
        val items: List<String>,
        override val captureEvents: Boolean = false,
    ) : Container

    /** Pixels arrive later through [ContainerSurface.image]. */
    data class Image(
        override val id: Int,
        override val name: String,
        override val rect: Rect,
        override val captureEvents: Boolean = false,
    ) : Container
}

/**
 * [appToken] identifies the app to the glasses (G2: the launch frame's `widgetId`); a page opened from a glasses
 * menu entry passes that entry's token ([net.prototux.nothingeven.core.device.plugins.HubMenuEntry]). Null lets the
 * driver use its own.
 */
data class SurfaceSpec(val appName: String, val containers: List<Container>, val appToken: Int? = null)

interface RenderSurface {
    val size: SurfaceSize
    val input: Flow<ForwardedInput>
    suspend fun close(): PortResult
}

/** The EvenHub container path; a framebuffer surface would be a second [RenderSurface] (decisions.md). */
interface ContainerSurface : RenderSurface {
    suspend fun layout(containers: List<Container>): PortResult
    suspend fun text(id: Int, text: String): PortResult

    /**
     * [gray4] holds 4-bit grey pixels sized to the image container: rows top-down, two pixels per byte,
     * high nibble first. The driver adds any wire format (G2: 4bpp BMP, `G2_BLE_PROTOCOL.md` §6.5).
     */
    suspend fun image(id: Int, gray4: ByteArray): PortResult
}

sealed interface OpenResult {
    data class Opened(val surface: ContainerSurface) : OpenResult
    data class Failed(val result: PortResult) : OpenResult
}
