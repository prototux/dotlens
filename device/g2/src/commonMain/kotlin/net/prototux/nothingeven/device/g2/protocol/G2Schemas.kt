package net.prototux.nothingeven.device.g2.protocol

import com.squareup.wire.Message
import com.squareup.wire.ProtoAdapter
import com.squareup.wire.WireEnum
import g2.conversate.ConversateCommandId
import g2.conversate.ConversateDataPackage
import g2.dashboard.DashboardDataPackage
import g2.dashboard.eDashboardCommandId
import g2.dev_config_protocol.DevCfgDataPackage
import g2.dev_config_protocol.eDevCfgCommandId
import g2.even_ai.EvenAIDataPackage
import g2.even_ai.eEvenAICommandId
import g2.evenhub.EvenHub_Cmd_List
import g2.evenhub.evenhub_main_msg_ctx
import g2.g2_setting.G2SettingPackage
import g2.g2_setting.g2_settingCommandId
import g2.glasses_case.GlassesCaseDataPackage
import g2.glasses_case.eGlassesCaseCommandId
import g2.health.HealthDataPackage
import g2.health.eHealthCommandId
import g2.logger.logger_Cmd_list
import g2.logger.logger_main_msg_ctx
import g2.menu.Menu_Cmd_List
import g2.menu.meun_main_msg_ctx
import g2.module_configure.module_configure_Cmd_list
import g2.module_configure.module_configure_main_msg_ctx
import g2.navigation.Navigation_Cmd_list
import g2.navigation.navigation_main_msg_ctx
import g2.notification.NotificationDataPackage
import g2.notification.eNotificationCommandId
import g2.onboarding.OnboardingDataPackage
import g2.onboarding.eOnboardingCommandId
import g2.quicklist.QuicklistDataPackage
import g2.quicklist.eQuicklistCommandId
import g2.ring.RingDataPackage
import g2.ring.eRingCommandId
import g2.sync_info.Sync_Info_Cmd_list
import g2.sync_info.sync_info_main_msg_ctx
import g2.dashboard_ext.DashboardExtPackage
import g2.dashboard_ext.dashboard_ext_cmd_list
import g2.note.NoteCommandId
import g2.note.NoteDataPackage
import g2.teleprompt.TelepromptCommandId
import g2.teleprompt.TelepromptDataPackage
import g2.terminal.TerminalCommandId
import g2.terminal.TerminalDataPackage
import g2.tracepoint.tracepoint_Cmd_list
import g2.tracepoint.tracepoint_main_msg_ctx
import g2.transcribe.TranscribeDataPackage
import g2.transcribe.eTranscribeCommandId
import g2.translate.TranslateDataPackage
import g2.translate.eTranslateCommandId

/** One [G2Schema] per protobuf service in `proto/g2/manifest.toml`. */
internal object G2Schemas {
    private inline fun <reified E> schema(
        adapter: ProtoAdapter<out Message<*, *>>,
        heartbeat: E? = null,
        noinline lookup: (Int) -> E?,
    ): G2Schema where E : Enum<E>, E : WireEnum = G2Schema(adapter, E::class, heartbeat, lookup)

    val dashboard = schema(DashboardDataPackage.ADAPTER) { eDashboardCommandId.fromValue(it) }
    val menu = schema(meun_main_msg_ctx.ADAPTER) { Menu_Cmd_List.fromValue(it) }
    val notification = schema(NotificationDataPackage.ADAPTER) { eNotificationCommandId.fromValue(it) }
    val translate = schema(TranslateDataPackage.ADAPTER, eTranslateCommandId.TRANSLATE_HEARTBEAT) {
        eTranslateCommandId.fromValue(it)
    }
    val teleprompt = schema(TelepromptDataPackage.ADAPTER, TelepromptCommandId.TELEPROMPT_HEART_BEAT) {
        TelepromptCommandId.fromValue(it)
    }
    val evenAi = schema(EvenAIDataPackage.ADAPTER, eEvenAICommandId.HEARTBEAT) { eEvenAICommandId.fromValue(it) }
    val navigation = schema(navigation_main_msg_ctx.ADAPTER, Navigation_Cmd_list.APP_SEND_HEARTBEAT_CMD) {
        Navigation_Cmd_list.fromValue(it)
    }
    val g2Setting = schema(G2SettingPackage.ADAPTER) { g2_settingCommandId.fromValue(it) }
    val transcribe = schema(TranscribeDataPackage.ADAPTER, eTranscribeCommandId.TRANSCRIBE_HEARTBEAT) {
        eTranscribeCommandId.fromValue(it)
    }
    val conversate = schema(ConversateDataPackage.ADAPTER, ConversateCommandId.CONVERSATE_HEART_BEAT) {
        ConversateCommandId.fromValue(it)
    }
    val quicklist = schema(QuicklistDataPackage.ADAPTER) { eQuicklistCommandId.fromValue(it) }
    val syncInfo = schema(sync_info_main_msg_ctx.ADAPTER) { Sync_Info_Cmd_list.fromValue(it) }
    val health = schema(HealthDataPackage.ADAPTER) { eHealthCommandId.fromValue(it) }
    val logger = schema(logger_main_msg_ctx.ADAPTER, logger_Cmd_list.CONNECT_HEART_PACKET) {
        logger_Cmd_list.fromValue(it)
    }
    val onboarding = schema(OnboardingDataPackage.ADAPTER, eOnboardingCommandId.HEARTBEAT) {
        eOnboardingCommandId.fromValue(it)
    }
    val tracepoint = schema(tracepoint_main_msg_ctx.ADAPTER, tracepoint_Cmd_list.TRACEPOINT_CONNECT_HEART_PACKET) {
        tracepoint_Cmd_list.fromValue(it)
    }
    val note = schema(NoteDataPackage.ADAPTER) { NoteCommandId.fromValue(it) }
    val dashboardExt = schema(DashboardExtPackage.ADAPTER) { dashboard_ext_cmd_list.fromValue(it) }
    val moduleConfigure = schema(module_configure_main_msg_ctx.ADAPTER) { module_configure_Cmd_list.fromValue(it) }
    val terminal = schema(TerminalDataPackage.ADAPTER, TerminalCommandId.TERMINAL_HEART_BEAT) {
        TerminalCommandId.fromValue(it)
    }
    val devConfig = schema(DevCfgDataPackage.ADAPTER, eDevCfgCommandId.BASE_CONNECT_HEART_BEAT) {
        eDevCfgCommandId.fromValue(it)
    }
    val glassesCase = schema(GlassesCaseDataPackage.ADAPTER) { eGlassesCaseCommandId.fromValue(it) }
    val ringRelay = schema(RingDataPackage.ADAPTER) { eRingCommandId.fromValue(it) }
    val evenHub = schema(evenhub_main_msg_ctx.ADAPTER, EvenHub_Cmd_List.APP_REQUEST_HEARTBEAT_PACKET) {
        EvenHub_Cmd_List.fromValue(it)
    }
}
