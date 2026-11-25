package net.prototux.nothingeven.device.g2.protocol

import g2.onboarding.OnboardingConfig
import g2.onboarding.OnboardingDataPackage
import g2.onboarding.eOnboardingCommandId
import g2.onboarding.eOnboardingProcessId
import g2.sync_info.Sync_Info_Cmd_list
import g2.sync_info.sync_info_main_msg_ctx

/** Small connection-time messages outside SID 128. */
object SystemMessages {
    /** Onboarding CONFIG FINISH (SID 16): without it the firmware keeps taps for its onboarding UI (v1). */
    fun onboardingFinish(msgId: Int): ByteArray =
        OnboardingDataPackage(
            commandId = eOnboardingCommandId.CONFIG,
            magicRandom = msgId,
            config = OnboardingConfig(processId = eOnboardingProcessId.FINISH),
        ).encode()

    /**
     * APP_REQUEST_SYNC_INFO (SID 13): the glasses then announce the foreground app and forward gestures
     * (`PROTOCOL_NATIVE.md` §11). The command is 0, so proto3 leaves field 1 out; v1 wrote `08 00`.
     */
    fun syncInfoRequest(msgId: Int): ByteArray =
        sync_info_main_msg_ctx(cmdList = Sync_Info_Cmd_list.APP_REQUEST_SYNC_INFO, magicRandom = msgId).encode()
}
