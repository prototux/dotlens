package net.prototux.nothingeven.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import net.prototux.nothingeven.core.link.LinkState
import net.prototux.nothingeven.platform.android.link.LinkPhase
import net.prototux.nothingeven.platform.android.link.LinkSummary

/** The persistent notification of [LinkService]. English only until the UI brings string resources. */
internal class LinkNotification(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    fun createChannel() {
        val channel = NotificationChannel(CHANNEL, "Glasses connection", NotificationManager.IMPORTANCE_LOW)
        channel.description = "Shown while NothingEven keeps the link to your glasses"
        manager.createNotificationChannel(channel)
    }

    fun build(summary: LinkSummary): Notification =
        Notification.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("NothingEven")
            .setContentText(textOf(summary))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openApp())
            .addAction(Notification.Action.Builder(null, "Disconnect", stopService()).build())
            .build()

    fun show(summary: LinkSummary) = manager.notify(ID, build(summary))

    private fun openApp(): PendingIntent? =
        context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
            PendingIntent.getActivity(context, 0, it, PendingIntent.FLAG_IMMUTABLE)
        }

    private fun stopService(): PendingIntent = PendingIntent.getService(
        context,
        0,
        Intent(context, LinkService::class.java).setAction(LinkService.ACTION_STOP),
        PendingIntent.FLAG_IMMUTABLE,
    )

    companion object {
        const val ID = 1
        const val CHANNEL = "link"

        fun textOf(summary: LinkSummary): String = listOfNotNull(glassesText(summary), summary.ring?.let { ringText(it) })
            .joinToString(" · ")

        private fun ringText(ring: LinkState): String? = when (ring) {
            LinkState.Idle -> null
            LinkState.Ready, LinkState.Probing -> "ring connected"
            LinkState.Connecting, LinkState.Negotiating, LinkState.Reviving -> "ring connecting"
            LinkState.Recovering -> "ring reconnecting"
            LinkState.Error -> "ring needs attention"
        }

        private fun glassesText(summary: LinkSummary): String = when (summary.phase) {
            LinkPhase.Starting -> "Starting"
            LinkPhase.NotPaired -> "No glasses paired"
            LinkPhase.Connecting -> "Connecting"
            LinkPhase.Connected -> "Connected"
            LinkPhase.PartlyConnected -> "Connected: ${summary.detail} lens only"
            LinkPhase.Recovering -> "Reconnecting"
            LinkPhase.NeedsAttention -> "Needs attention (${summary.detail} lens); open the app"
            LinkPhase.Failed -> "Restarting after an error: ${summary.detail}"
        }
    }
}
