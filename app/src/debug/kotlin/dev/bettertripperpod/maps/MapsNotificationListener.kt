package dev.bettertripperpod.maps

import android.os.Process
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

class MapsNotificationListener : NotificationListenerService() {
    override fun onListenerConnected() {
        MapsAttachment.listenerConnected(this)
        MapsProbe.listenerConnected(this)
    }

    override fun onListenerDisconnected() {
        MapsAttachment.listenerDisconnected(this)
        MapsProbe.listenerDisconnected(this)
    }

    override fun onDestroy() {
        MapsAttachment.listenerDisconnected(this)
        MapsProbe.listenerDisconnected(this)
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (!sbn.isCurrentUsersMapsNotification()) return
        MapsAttachment.posted(this, sbn)
        MapsProbe.posted(this, sbn)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification, rankingMap: RankingMap, reason: Int) {
        if (!sbn.isCurrentUsersMapsNotification()) return
        MapsAttachment.removed(this, sbn.key)
        MapsProbe.removed(this, sbn, reason)
    }

    internal fun activeMapsNotifications(limit: Int): List<StatusBarNotification>? = try {
        activeNotifications?.asSequence()?.filter { it.isCurrentUsersMapsNotification() }?.take(limit)?.toList()
    } catch (_: RuntimeException) {
        null
    }

    private fun StatusBarNotification.isCurrentUsersMapsNotification(): Boolean =
        packageName == MAPS_PACKAGE && user == Process.myUserHandle()
}
