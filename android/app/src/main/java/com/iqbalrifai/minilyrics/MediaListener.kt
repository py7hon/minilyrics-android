package com.iqbalrifai.minilyrics

/**
 * Notification access (MediaSession detection) + second, more persistent
 * home for the AOD screen receiver: this service is bound by the system
 * whenever notification access is granted, even if OverlayService was
 * killed. Events are deduplicated in AodTrigger.
 */
class MediaListener : android.service.notification.NotificationListenerService() {
    private val screenReceiver = AodScreenReceiver()
    private var registered = false
    override fun onCreate() {
        super.onCreate(); registerScreenReceiver()
    }
    override fun onListenerConnected() {
        super.onListenerConnected(); registerScreenReceiver()
        AodLog.log(this, L.logListenerConnected)
    }
    override fun onListenerDisconnected() {
        AodLog.log(this, L.logListenerDisconnected)
        super.onListenerDisconnected()
    }
    override fun onDestroy() {
        if (registered) try { unregisterReceiver(screenReceiver) } catch (e: Exception) {}
        registered = false
        super.onDestroy()
    }
    private fun registerScreenReceiver() {
        if (registered) return
        try {
            registerReceiver(screenReceiver, AodScreenReceiver.filter())
            registered = true
        } catch (e: Exception) { /* best effort */ }
    }
}
