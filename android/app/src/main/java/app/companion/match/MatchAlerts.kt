package app.companion.match

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import app.companion.MainActivity
import app.companion.R

/** Loud "match found" notification. The phone only alerts: Accept is done in the League client on the PC. */
class MatchAlerts(private val ctx: Context) {
    private val nm get() = ctx.getSystemService(NotificationManager::class.java)

    fun canNotify() = Build.VERSION.SDK_INT < 33 || ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun ensureChannel() {
        val ch = NotificationChannel(CHANNEL, "Match found", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "League of Legends ready check (accept on your PC)"
            enableVibration(true); vibrationPattern = longArrayOf(0, 500, 200, 500, 200, 900)
            // alarm usage: loud, and audible when the ringer is on vibrate-only policies that allow alarms
            setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM), AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
        }
        nm.createNotificationChannel(ch)
    }

    fun found() {
        if (!canNotify()) return
        ensureChannel()
        val open = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        nm.notify(ID, Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(R.mipmap.ic_launcher).setContentTitle("Match found")
            .setContentText("Accept in the League client on your PC")
            .setCategory(Notification.CATEGORY_ALARM).setContentIntent(open)
            .setOnlyAlertOnce(true).setTimeoutAfter(15_000).build())
    }

    fun over() = nm.cancel(ID)

    companion object { const val CHANNEL = "match_found"; const val ID = 4201 }
}
