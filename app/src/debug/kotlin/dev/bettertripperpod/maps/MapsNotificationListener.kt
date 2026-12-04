package dev.bettertripperpod.maps

import android.os.Process
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

class MapsNotificationListener : NotificationListenerService() {
    override fun onListenerConnected() {
        MapsProbe.listenerConnected(this)
    }

    override fun onListenerDisconnected() {
        MapsProbe.listenerDisconnected(this)
    }

    override fun onDestroy() {
        MapsProbe.listenerDisconnected(this)
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.isCurrentUsersMapsNotification()) MapsProbe.posted(this, sbn)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        if (sbn.isCurrentUsersMapsNotification()) MapsProbe.removed(this, sbn.key)
    }

    internal fun activeMapsNotifications(limit: Int): List<StatusBarNotification>? = try {
        activeNotifications?.asSequence()?.filter { it.isCurrentUsersMapsNotification() }?.take(limit)?.toList()
    } catch (_: RuntimeException) {
        null
    }

    private fun StatusBarNotification.isCurrentUsersMapsNotification(): Boolean =
        packageName == MAPS_PACKAGE && user == Process.myUserHandle()
}
