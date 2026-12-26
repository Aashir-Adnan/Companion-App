package app.companion.claude

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import app.companion.MainActivity
import app.companion.R

/** Android notifications for [ClaudeAlert]s. Silently does nothing without the notification permission. */
class ClaudeNotifier(private val ctx: Context) {
    private val channel = "claude"

    fun allowed() = Build.VERSION.SDK_INT < 33 || ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun show(a: ClaudeAlert) {
        if (!allowed()) return
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(NotificationChannel(channel, ctx.getString(R.string.claude_channel), NotificationManager.IMPORTANCE_DEFAULT))
        val text = ctx.getString(when (a.kind) { ClaudeKind.Finished -> R.string.claude_notif_finished; ClaudeKind.Waiting -> R.string.claude_notif_waiting; else -> R.string.claude_notif_error })
        val open = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(ctx, channel).setSmallIcon(R.drawable.ic_mark_small).setContentTitle(a.name).setContentText(text)
            .setContentIntent(open).setAutoCancel(true).setCategory(NotificationCompat.CATEGORY_STATUS).build()
        nm.notify(a.sessionId.hashCode(), n) // one per session: a newer state replaces the older notification
    }
}
