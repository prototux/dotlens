package net.prototux.nothingeven.device.g2.protocol

import g2.notification.NotificationControl
import g2.notification.NotificationDataPackage
import g2.notification.NotificationWhitelistCtrl
import g2.notification.eNotificationCommandId
import net.prototux.nothingeven.core.device.NotificationDisplay

/**
 * SID 4 control messages (`proto/g2/notification.proto`). The firmware drops Android notifications while
 * `notifEnable` is 0 and shows none on its own while `autoDispEnable` is 0; `whitelistDisable` = 1 lets every app
 * through (openCFW `message_notify_ctrl`, `message_notify_whitelist_ctrl`, `display_ble_ancc_whitelist.c`, MIT).
 * The official app sends the control on every connect (`G2_BLE_PROTOCOL.md` §4 row 17); MentraOS sends both
 * before any notification. The bytes match the app's capture `08 01 10 33 1a 06 08 01 10 01 18 05`
 * (even-g2-protocol `test_notification_enable_matches_app_bytes`).
 */
object NotificationMessages {
    fun control(msgId: Int, display: NotificationDisplay): ByteArray =
        NotificationDataPackage(
            commandId = eNotificationCommandId.NOTIFICATION_CTRL,
            magicRandom = msgId,
            ctrl = NotificationControl(
                notifEnable = 1,
                autoDispEnable = if (display.autoDisplay) 1 else 0,
                dispTime = display.displaySeconds,
                avoidDisturbEnable = if (display.doNotDisturb) 1 else 0,
            ),
        ).encode()

    fun whitelistControl(msgId: Int, disableWhitelist: Boolean): ByteArray =
        NotificationDataPackage(
            commandId = eNotificationCommandId.NOTIFICATION_WHITELIST_CTRL,
            magicRandom = msgId,
            whitelistCtrl = NotificationWhitelistCtrl(whitelistDisable = if (disableWhitelist) 1 else 0),
        ).encode()
}
