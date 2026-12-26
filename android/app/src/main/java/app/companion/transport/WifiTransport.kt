package app.companion.transport

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.util.Log
import java.io.IOException
import java.net.ConnectException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** Why the Wi-Fi path failed, for the checklist's Network/Computer rows. */
class NetFail(val kind: Kind, msg: String) : IOException(msg) {
    enum class Kind { NotOnNetwork, PcNotFound, Refused, NoAnswer }
}

/** Pure LAN helpers (unit-tested). */
object Lan {
    const val SERVICE = "_kon._tcp"

    /** DNS-SD instance name -> plain text: "\032" escapes decoded, a " (2)" conflict suffix dropped. */
    fun plainName(s: String): String {
        val d = Regex("""\\(\d{3})""").replace(s) { it.groupValues[1].toInt().toChar().toString() }.replace("\\.", ".")
        return d.replace(Regex(""" \(\d+\)$"""), "")
    }

    /** Is this advert the paired PC? Instance name = PC name (case-insensitive, DNS-SD may append " (2)"). */
    fun matches(serviceName: String, pcName: String) = plainName(serviceName).equals(pcName, ignoreCase = true)

    /** Only connect inside the LAN: private or link-local IPv4/IPv6 (a spoofed advert can't send us elsewhere). */
    fun inScope(a: InetAddress) = a.isSiteLocalAddress || a.isLinkLocalAddress ||
        (a.address.size == 16 && (a.address[0].toInt() and 0xfe) == 0xfc) // IPv6 ULA fc00::/7

    /** "ip:port" -> address, or null. */
    fun parse(hp: String?): InetSocketAddress? {
        val h = hp?.substringBeforeLast(':', "")?.trim('[', ']')?.ifEmpty { null } ?: return null
        val p = hp.substringAfterLast(':').toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
        return runCatching { InetSocketAddress(InetAddress.getByName(h), p) }.getOrNull()?.takeIf { inScope(it.address) }
    }
}

/** What the Wi-Fi transport needs from Android: is there a LAN, and where is the PC. */
interface LanEnv {
    fun onLan(): Boolean
    /** Resolve the PC's advert by name; null if not seen within [timeoutMs]. */
    fun find(pcName: String, timeoutMs: Long): InetSocketAddress?
}

/** NsdManager discovery, holding a Wi-Fi multicast lock only while looking. */
class AndroidLan(private val ctx: Context) : LanEnv {
    @Suppress("DEPRECATION") // allNetworks: also counts Wi-Fi without internet (a home LAN) when mobile data is the default network
    override fun onLan(): Boolean {
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return false
        return cm.allNetworks.any { n -> cm.getNetworkCapabilities(n)?.let { it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || it.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) } == true }
    }

    override fun find(pcName: String, timeoutMs: Long): InetSocketAddress? {
        val nsd = ctx.getSystemService(NsdManager::class.java) ?: return null
        val lock = ctx.applicationContext.getSystemService(WifiManager::class.java)?.createMulticastLock("kon-discovery")?.apply { setReferenceCounted(false) }
        val found = AtomicReference<InetSocketAddress?>(null)
        val done = CountDownLatch(1)
        val resolving = java.util.concurrent.atomic.AtomicBoolean(false)
        val listener = object : NsdManager.DiscoveryListener {
            override fun onServiceFound(info: NsdServiceInfo) {
                if (!Lan.matches(info.serviceName, pcName) || !resolving.compareAndSet(false, true)) return
                @Suppress("DEPRECATION") // resolveService: the API 34 replacement does not exist below 34
                nsd.resolveService(info, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(i: NsdServiceInfo, code: Int) { Log.w(TAG, "resolve failed $code"); resolving.set(false) }
                    override fun onServiceResolved(i: NsdServiceInfo) {
                        val addrs = if (Build.VERSION.SDK_INT >= 34) i.hostAddresses else listOfNotNull(@Suppress("DEPRECATION") i.host)
                        addrs.firstOrNull(Lan::inScope)?.let { found.set(InetSocketAddress(it, i.port)); done.countDown() } ?: resolving.set(false)
                    }
                })
            }
            override fun onServiceLost(info: NsdServiceInfo) {}
            override fun onDiscoveryStarted(t: String) {}
            override fun onDiscoveryStopped(t: String) {}
            override fun onStartDiscoveryFailed(t: String, code: Int) { Log.w(TAG, "discovery failed $code"); done.countDown() }
            override fun onStopDiscoveryFailed(t: String, code: Int) {}
        }
        lock?.acquire()
        try {
            nsd.discoverServices(Lan.SERVICE, NsdManager.PROTOCOL_DNS_SD, listener)
            done.await(timeoutMs, TimeUnit.MILLISECONDS)
        } finally {
            runCatching { nsd.stopServiceDiscovery(listener) }
            runCatching { lock?.release() }
        }
        return found.get()
    }

    private companion object { const val TAG = "KonLAN" }
}

/** A Wi-Fi connection; [viaLast] = reached on the remembered address, not a fresh DNS-SD answer. */
class LanConnection(s: Socket, val addr: InetSocketAddress, val viaLast: Boolean) : Connection by StreamConnection(s.getInputStream(), s.getOutputStream(), { s.close() })

/**
 * Wi-Fi (LAN) link to the PC: resolve the PC's `_kon._tcp` advert by name each time (IPs change),
 * else fall back to the last address that worked. Always the v2 encrypted handshake.
 * Blocking: call on Dispatchers.IO.
 */
class WifiTransport(private val env: LanEnv, private val pcName: String, private val last: () -> String?, private val remember: (String) -> Unit,
                    private val findMs: Long = 3000) : Transport {
    override val name = "wifi"
    override val requireSecure = true

    override fun open(): Connection {
        if (!env.onLan()) throw NetFail(NetFail.Kind.NotOnNetwork, "not on Wi-Fi")
        env.find(pcName, findMs)?.let { a -> return connect(a, false).also { remember("${a.address.hostAddress}:${a.port}") } }
        val l = Lan.parse(last()) ?: throw NetFail(NetFail.Kind.PcNotFound, "$pcName not advertised on this network")
        return try { connect(l, true) } catch (e: NetFail) { throw NetFail(NetFail.Kind.PcNotFound, "$pcName not advertised; last address ${e.message}") }
    }

    private fun connect(a: InetSocketAddress, viaLast: Boolean): LanConnection {
        val s = Socket()
        try {
            s.tcpNoDelay = true
            s.connect(a, if (viaLast) 1500 else 4000)
            return LanConnection(s, a, viaLast)
        } catch (e: ConnectException) { s.close(); throw NetFail(NetFail.Kind.Refused, "refused (firewall, or Kön not listening)") }
        catch (e: SocketTimeoutException) { s.close(); throw NetFail(NetFail.Kind.NoAnswer, "no answer (firewall?)") }
        catch (e: IOException) { s.close(); throw NetFail(NetFail.Kind.NoAnswer, e.message ?: "unreachable") }
    }
}
