package net.prototux.nothingeven.device.g2.protocol

import g2.dashboard.AppResetClearAllDataMsg
import g2.dashboard.AppRespondToDashboard
import g2.dashboard.DashboardContent
import g2.dashboard.DashboardDataPackage
import g2.dashboard.DashboardReceiveFromApp
import g2.dashboard.Schedule
import g2.dashboard.eDashboardCommandId
import g2.dashboard.rScheduleWidget
import g2.dashboard.rWidgetComponent

/** Native dashboard (SID 1, `PROTOCOL_NATIVE.md` §2). */
object DashboardMessages {
    /**
     * `packageId` correlates a push with `Dashboard_Respond`; MentraOS always sends 1 and it works
     * (`PROTOCOL_NATIVE.md` §2, VERIFIED), so it need not increment.
     */
    const val PACKAGE_ID = 1

    /** Title/location cap of v1 `schedule_push`; the firmware limit is unverified on hardware. */
    const val SCHEDULE_TEXT_MAX = 60

    /** `scheduleAuthority` of every captured schedule push; its meaning is unknown. */
    private const val SCHEDULE_AUTHORITY = 1

    /** The `cmd` value of clear-all is unknown; 1 is v1's guess (0 would be omitted on the wire). */
    private const val CLEAR_ALL_CMD = 1

    /** APP_REQUEST_CLEAR_ALL_DATA `{1:13, 2:id, 15:{1:1}}`. Wipes at least the news widget. */
    fun clearAll(msgId: Int): ByteArray =
        DashboardDataPackage(
            commandId = eDashboardCommandId.APP_REQUEST_CLEAR_ALL_DATA,
            magicRandom = msgId,
            ResClearAllData = AppResetClearAllDataMsg(cmd = CLEAR_ALL_CMD),
        ).encode()

    /**
     * One schedule slot. Always push a complete set, slots 0..total-1 (§2 "Overwrite fully").
     * [endLocalEpoch] is the end time shifted by the local UTC offset: the glasses treat timestamps as local
     * time (v1 `schedule_push`).
     */
    fun schedule(msgId: Int, index: Int, total: Int, title: String, time: String, endLocalEpoch: Long, location: String?): ByteArray {
        require(index in 0 until total) { "slot $index outside 0 until $total" }
        val slot = Schedule(
            scheduleId = index + 1,
            title = title.take(SCHEDULE_TEXT_MAX),
            location = location.orEmpty().take(SCHEDULE_TEXT_MAX),
            time = time,
            endTimestamp = endLocalEpoch.toInt(),
        )
        val widget = rScheduleWidget(
            scheduleTotal = total,
            scheduleNum = index,
            schedule = slot,
            scheduleAuthority = SCHEDULE_AUTHORITY,
        )
        return scheduleWidget(msgId, widget)
    }

    /** Schedule-only clear: total 0, no slot (§2, VERIFIED). */
    fun scheduleClear(msgId: Int): ByteArray =
        scheduleWidget(msgId, rScheduleWidget(scheduleTotal = 0, scheduleNum = 0, scheduleAuthority = SCHEDULE_AUTHORITY))

    /** Answer to the glasses' cmd 3: APP_RECEIVE with the glasses' own magic (§2.5, "the magic must equal"). */
    fun appReceive(glassesMagic: Int, packageId: Int): ByteArray =
        DashboardDataPackage(
            commandId = eDashboardCommandId.APP_RECEIVE,
            magicRandom = glassesMagic,
            appRespond = AppRespondToDashboard(packageId = packageId),
        ).encode()

    private fun scheduleWidget(msgId: Int, widget: rScheduleWidget): ByteArray =
        DashboardDataPackage(
            commandId = eDashboardCommandId.Dashboard_Receive,
            magicRandom = msgId,
            dashboardReceive = DashboardReceiveFromApp(
                packageId = PACKAGE_ID,
                bashboardConfig = DashboardContent(widgetComponents = rWidgetComponent(schedule = widget)),
            ),
        ).encode()
}
