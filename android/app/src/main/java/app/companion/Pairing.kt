package app.companion

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import app.companion.proto.B64
import org.json.JSONObject

/**
 * Contents of the pairing QR: {"v":1,"name","bt","secret"} (+ v2 desktops: "lan": Wi-Fi port; + optional dev-only "tcp":"host:port").
 * `name` doubles as the PC's DNS-SD instance name on the LAN.
 */
data class Pairing(val name: String, val bt: String, val secret: ByteArray, val tcp: String? = null, val lan: Int? = null) {
    companion object {
        fun parse(text: String): Pairing? = runCatching {
            val j = JSONObject(text)
            require(j.getInt("v") == 1)
            Pairing(j.optString("name", "PC"), j.optString("bt").let { b -> if (b.isBlank()) "" else app.companion.transport.BtErrors.normalizeMac(b) ?: error("bad bt") }, B64.dec(j.getString("secret")).also { require(it.size >= 16) },
                j.optString("tcp").ifEmpty { null }, j.optInt("lan", 0).takeIf { it in 1..65535 })
        }.getOrNull()
    }
}

/** Secret lives in Keystore-backed EncryptedSharedPreferences. */
class PairingStore(private val sp: SharedPreferences) {
    constructor(ctx: Context) : this(EncryptedSharedPreferences.create(
        ctx, "pairing", MasterKey.Builder(ctx).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM))

    fun load(): Pairing? {
        val s = sp.getString("secret", null) ?: return null
        return Pairing(sp.getString("name", "PC")!!, sp.getString("bt", "")!!, B64.dec(s), sp.getString("tcp", null), sp.getString("lan", null)?.toIntOrNull())
    }
    fun save(p: Pairing) = sp.edit().putString("secret", B64.enc(p.secret)).putString("name", p.name)
        .putString("bt", p.bt).putString("tcp", p.tcp).putString("lan", p.lan?.toString()).remove("lanLast").apply()
    fun clear() = sp.edit().remove("secret").remove("name").remove("bt").remove("tcp").remove("lan").remove("lanLast").commit() // commit: must be gone before the reconnect loop re-reads; keeps UI prefs

    /** Last address ("ip:port") the PC answered on over Wi-Fi: the fallback when DNS-SD finds nothing (multicast-blocking routers). */
    var lanLast: String?
        get() = sp.getString("lanLast", null)
        set(v) { sp.edit().putString("lanLast", v).apply() }

    /** Home pages switched off on the garage board (ids from the page registry). Stored as "off" so new pages start on. */
    var disabledPages: Set<String>
        get() = sp.getString("disabledPages", "")!!.split(',').filter { it.isNotEmpty() }.toSet()
        set(v) { sp.edit().putString("disabledPages", v.joinToString(",")).apply() }

    var onboarded: Boolean
        get() = sp.getBoolean("onboarded", false)
        set(v) { sp.edit().putBoolean("onboarded", v).apply() }

    /** The notification-permission popup (Claude Code alerts) has been shown once. */
    var notifAsked: Boolean
        get() = sp.getBoolean("notifAsked", false)
        set(v) { sp.edit().putBoolean("notifAsked", v).apply() }
}
