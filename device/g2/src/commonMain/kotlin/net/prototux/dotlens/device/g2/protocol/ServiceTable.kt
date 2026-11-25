package net.prototux.nothingeven.device.g2.protocol

import com.squareup.wire.Message
import com.squareup.wire.ProtoAdapter
import com.squareup.wire.WireEnum
import kotlin.reflect.KClass

/** How frames on one service id are decoded. Null [G2Service.schema] means the service is not protobuf. */
class G2Schema internal constructor(
    val adapter: ProtoAdapter<out Message<*, *>>,
    val commandEnum: KClass<out WireEnum>,
    /** The service's own heartbeat command, if it has one. */
    val heartbeat: WireEnum?,
    private val lookup: (Int) -> WireEnum?,
) {
    /** The command enum entry for [value], null when this schema does not know it (an unknown command). */
    fun command(value: Int): WireEnum? = lookup(value)
}

class G2Service internal constructor(val sid: Int, val key: String, val schema: G2Schema?) {
    override fun toString(): String = "G2Service($sid $key)"
}

/**
 * The G2 dispatch table: service id -> schema. Mirrors `proto/g2/manifest.toml`, which is the source of
 * truth; `ManifestConsistencyTest` (jvmTest) fails when the two drift.
 */
object ServiceTable {
    // Service ids used by the driver itself (service_id_def.proto).
    const val DASHBOARD = 1
    const val MENU = 3
    const val NOTIFICATION = 4
    const val EVEN_AI = 7
    const val G2_SETTING = 9
    const val SYNC_INFO = 13
    const val ONBOARDING = 16
    const val DEV_CONFIG = 128
    const val FILE_CMD = 196
    const val FILE_DATA = 197
    const val EVENHUB = 224

    val services: List<G2Service> = listOf(
        G2Service(1, "dashboard", G2Schemas.dashboard),
        G2Service(3, "menu", G2Schemas.menu),
        G2Service(4, "notification", G2Schemas.notification),
        G2Service(5, "translate", G2Schemas.translate),
        G2Service(6, "teleprompt", G2Schemas.teleprompt),
        G2Service(7, "even_ai", G2Schemas.evenAi),
        G2Service(8, "navigation", G2Schemas.navigation),
        G2Service(9, "g2_setting", G2Schemas.g2Setting),
        G2Service(10, "transcribe", G2Schemas.transcribe),
        G2Service(11, "conversate", G2Schemas.conversate),
        G2Service(12, "quicklist", G2Schemas.quicklist),
        G2Service(13, "sync_info", G2Schemas.syncInfo),
        G2Service(14, "health", G2Schemas.health),
        G2Service(15, "logger", G2Schemas.logger),
        G2Service(16, "onboarding", G2Schemas.onboarding),
        G2Service(17, "tracepoint", G2Schemas.tracepoint),
        G2Service(18, "note", G2Schemas.note),
        G2Service(31, "dashboard_ext", G2Schemas.dashboardExt),
        G2Service(32, "module_configure", G2Schemas.moduleConfigure),
        G2Service(33, "system_alert", null),
        G2Service(34, "system_close", null),
        G2Service(48, "terminal", G2Schemas.terminal),
        G2Service(128, "dev_config", G2Schemas.devConfig),
        G2Service(129, "glasses_case", G2Schemas.glassesCase),
        G2Service(144, "ring_raw", null),
        G2Service(145, "ring_relay", G2Schemas.ringRelay),
        G2Service(192, "ota_cmd", null),
        G2Service(193, "ota_data", null),
        G2Service(194, "export_cmd", null),
        G2Service(195, "export_data", null),
        G2Service(196, "file_cmd", null),
        G2Service(197, "file_data", null),
        G2Service(198, "file_export_cmd", null),
        G2Service(199, "file_export_data", null),
        G2Service(224, "evenhub", G2Schemas.evenHub),
    )

    private val bySid: Map<Int, G2Service> = services.associateBy { it.sid }

    init {
        check(bySid.size == services.size) { "duplicate sid in ServiceTable" }
    }

    operator fun get(sid: Int): G2Service? = bySid[sid]

    fun key(sid: Int): String = bySid[sid]?.key ?: "sid-$sid"
}
