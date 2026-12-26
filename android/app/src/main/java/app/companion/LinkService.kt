package app.companion

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder

/** Keeps the process (and so the PC link) alive with the screen off, so a match alert can arrive. Quiet ongoing notification. */
class LinkService : Service() {
    override fun onBind(i: Intent?): IBinder? = null
    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("link", "Connection", NotificationManager.IMPORTANCE_MIN))
        val n = Notification.Builder(this, "link").setSmallIcon(R.mipmap.ic_launcher).setContentTitle("Kön").setContentText("Connected to your PC for alerts").setOngoing(true).build()
        runCatching { startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE) }.onFailure { stopSelf() } // e.g. Bluetooth permission not granted yet
        return START_STICKY
    }
}
