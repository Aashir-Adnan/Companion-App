package app.companion.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

data class UpdateInfo(val version: String, val apkUrl: String)

object Updater {
    /** Semver-ish compare ("v1.2.3", "1.2.3-rc1"): numeric core, a pre-release sorts below its release. */
    fun compare(a: String, b: String): Int {
        fun core(s: String) = s.trim().removePrefix("v").removePrefix("V").substringBefore('+').substringBefore('-')
            .split('.').map { it.toIntOrNull() ?: 0 }
        fun pre(s: String) = s.trim().removePrefix("v").substringBefore('+').contains('-')
        val x = core(a); val y = core(b)
        for (i in 0 until maxOf(x.size, y.size)) {
            val c = (x.getOrElse(i) { 0 }).compareTo(y.getOrElse(i) { 0 })
            if (c != 0) return c
        }
        return pre(b).compareTo(pre(a)) // a without pre-release > a with it
    }

    fun isNewer(latest: String, current: String) = compare(latest, current) > 0

    /** Parse GitHub /releases/latest JSON; null if no .apk asset. */
    fun parse(json: String): UpdateInfo? {
        val j = JSONObject(json)
        val assets = j.optJSONArray("assets") ?: return null
        for (i in 0 until assets.length()) {
            val a = assets.getJSONObject(i)
            if (a.optString("name").endsWith(".apk")) return UpdateInfo(j.optString("tag_name"), a.optString("browser_download_url"))
        }
        return null
    }

    /** Returns an update newer than [current], or null (also on any network error: never blocks the app). */
    fun check(repo: String, current: String): UpdateInfo? = runCatching {
        val c = URL("https://api.github.com/repos/$repo/releases/latest").openConnection() as HttpURLConnection
        c.connectTimeout = 8000; c.readTimeout = 8000
        c.setRequestProperty("Accept", "application/vnd.github+json")
        if (c.responseCode != 200) return null
        parse(c.inputStream.bufferedReader().readText())?.takeIf { isNewer(it.version, current) }
    }.getOrNull()

    /** Downloads the APK and opens the system installer. Returns false if the user must first allow installs from this app. */
    fun downloadAndInstall(ctx: Context, info: UpdateInfo): Boolean {
        if (!ctx.packageManager.canRequestPackageInstalls()) {
            ctx.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return false
        }
        val dir = File(ctx.cacheDir, "updates").apply { mkdirs() }
        val f = File(dir, "update.apk")
        (URL(info.apkUrl).openConnection() as HttpURLConnection).apply { instanceFollowRedirects = true; connectTimeout = 15000 }
            .inputStream.use { i -> f.outputStream().use { i.copyTo(it) } }
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f)
        ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
        return true
    }
}
