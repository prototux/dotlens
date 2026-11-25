package net.prototux.nothingeven.device.g2.protocol

import g2.common.eErrorCode
import g2.dashboard.DashboardDataPackage
import g2.dashboard.DashboardReceiveFLAG
import g2.dev_config_protocol.DevCfgDataPackage
import g2.evenhub.EvenHub_Cmd_List
import g2.evenhub.EvenHub_ErrorCode_List
import g2.evenhub.evenhub_main_msg_ctx
import g2.g2_setting.Device_Respond_Flag
import g2.g2_setting.G2SettingPackage
import g2.notification.NotificationDataPackage

/** Finds the error a reply reports, in the header or in the service's own status field. */
object ReplyCheck {
    class Error(val code: Int?, val detail: String)

    /** EvenHub status values that mean success, per response (`EvenHub_ErrorCode_List`). */
    private val HUB_OK = setOf(
        EvenHub_ErrorCode_List.APP_REQUEST_CREATE_PAGE_SUCCESS,
        EvenHub_ErrorCode_List.APP_REQUEST_REBUILD_PAGE_SUCCESS,
        EvenHub_ErrorCode_List.APP_REQUEST_UPGRADE_TEXT_DATA_SUCCESS,
        EvenHub_ErrorCode_List.APP_REQUEST_UPGRADE_SHUTDOWN_SUCCESS,
        EvenHub_ErrorCode_List.APP_REQUEST_UPGRADE_HEARTBEAT_PACKET_SUCCESS,
        EvenHub_ErrorCode_List.APP_REQUEST_UPGRADE_IMAGE_RAW_DATA_SUCCESS,
    )

    /** Null when [inbound] reports success (or has no status field this driver knows). */
    fun error(inbound: Inbound): Error? = when (inbound) {
        is Inbound.Rejected -> Error(inbound.message.resultCode, "${ServiceTable.key(inbound.message.sid)} result code")
        is Inbound.Binary -> fileError(inbound)
        is Inbound.Decoded -> when (val body = inbound.body) {
            is DevCfgDataPackage -> devCfg(body)
            is G2SettingPackage -> body.deviceRespondToApp
                ?.takeIf { it.receiveFlag != Device_Respond_Flag.DEVICE_RESPOND_SUCCESS }
                ?.let { Error(it.receiveFlag.value, "settings: ${it.receiveFlag}") }
            is DashboardDataPackage -> body.dashboardRespond
                ?.takeIf { it.flag != DashboardReceiveFLAG.DASHBOARD_RECEIVED_SUCCESS }
                ?.let { Error(it.flag.value, "dashboard: ${it.flag}") }
            is NotificationDataPackage -> body.resp
                ?.takeIf { it.errorCode != eErrorCode.SUCCESS }
                ?.let { Error(it.errorCode.value, "notification: ${it.errorCode}") }
            is evenhub_main_msg_ctx -> hub(body)
            else -> null
        }
        // A reply the schema could not decode still answered the request; the decoder logs it as unknown.
        is Inbound.Unknown -> null
    }

    private fun devCfg(body: DevCfgDataPackage): Error? {
        body.commandException?.let { return Error(it.result.value, "dev_config ${it.commandId}: ${it.result}") }
        val result = body.timeSync?.result ?: return null
        return if (result == eErrorCode.SUCCESS) null else Error(result.value, "time sync: $result")
    }

    private fun hub(body: evenhub_main_msg_ctx): Error? {
        val status = when (body.Cmd) {
            EvenHub_Cmd_List.OS_RESPONSE_CREATE_STARTUP_PAGE_PACKET -> body.StartupResCmd?.ResCmdMsg
            EvenHub_Cmd_List.OS_RESPONSE_TEXT_DATA_PACKET -> body.TextResCmd?.ResCmdMsg
            EvenHub_Cmd_List.OS_RESPONSE_REBUILD_PAGE_PACKET -> body.RebuildResCmd?.ResCmdMsg
            EvenHub_Cmd_List.OS_RESPONSE_SHUTDOWN_PAGE_PACKET -> body.ShutDownResCmd?.ResCmdMsg
            // An omitted ErrorCode decodes as 0 (in HUB_OK); the official acks were not decoded further (§6.5).
            EvenHub_Cmd_List.OS_RESPONSE_IMAGE_RAW_DATA_PACKET -> body.ImgResCmd?.ErrorCode
            else -> null
        } ?: return null
        return if (status in HUB_OK) null else Error(status.value, "evenhub: $status")
    }

    private fun fileError(inbound: Inbound.Binary): Error? {
        if (inbound.service.sid != ServiceTable.FILE_CMD && inbound.service.sid != ServiceTable.FILE_DATA) return null
        val ack = FileService.parseAck(inbound.message.payload)
            ?: return Error(null, "file service ack of ${inbound.message.payload.size} B")
        return if (ack.ok) null else Error(ack.status, "file phase ${ack.phase}: ${FileService.statusName(ack.status)}")
    }
}
