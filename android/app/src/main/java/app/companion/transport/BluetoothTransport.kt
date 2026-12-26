package app.companion.transport

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.util.Log
import java.io.IOException
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * RFCOMM client to the BT MAC from the pairing QR. Insecure RFCOMM first: our HMAC handshake authenticates, and
 * secure RFCOMM forces OS bonding which the Windows server may not do. Falls back to secure once on a quick failure.
 * Blocking: call off the main thread (ConnectionManager runs on Dispatchers.IO).
 */
class BluetoothTransport(private val ctx: Context, private val mac: String) : Transport {
    override val name = "bluetooth"
    override val requireSecure = false // v0.4.x desktops only speak the legacy handshake; a v2 desktop's offer is always taken
    private val watchdog = Executors.newSingleThreadScheduledExecutor { r -> Thread(r).apply { isDaemon = true } }

    @SuppressLint("MissingPermission") // ConnectionManager only builds this transport when BLUETOOTH_CONNECT is granted
    override fun open(): Connection {
        val adapter = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter ?: throw IOException("no Bluetooth")
        if (!adapter.isEnabled) throw IOException("Bluetooth off")
        val addr = BtErrors.normalizeMac(mac) ?: throw IOException("bad Bluetooth address '$mac'")
        val dev = adapter.getRemoteDevice(addr)
        Log.i(TAG, "connect $addr uuid=$SERVICE_UUID bond=${dev.bondState}")
        val t0 = System.currentTimeMillis()
        val sock = try {
            connect(insecure = true) { dev.createInsecureRfcommSocketToServiceRecord(SERVICE_UUID) }
        } catch (e: Exception) {
            if (e !is IOException && e !is SecurityException) throw e
            val waited = System.currentTimeMillis() - t0
            Log.w(TAG, "insecure failed after ${waited}ms: ${e.message}")
            if (e is SecurityException || waited >= TIMEOUT_MS - 500) throw e // permission or already timed out: a retry won't help
            try { connect(insecure = false) { dev.createRfcommSocketToServiceRecord(SERVICE_UUID) } }
            catch (e2: Exception) { Log.w(TAG, "secure failed: ${e2.message}"); throw e } // report the insecure error: it is the primary path
        }
        Log.i(TAG, "connected in ${System.currentTimeMillis() - t0}ms")
        return StreamConnection(sock.inputStream, sock.outputStream) { sock.close() }
    }

    @SuppressLint("MissingPermission")
    private fun connect(insecure: Boolean, make: () -> BluetoothSocket): BluetoothSocket {
        val sock = make()
        var timedOut = false
        val kill = watchdog.schedule({ timedOut = true; runCatching { sock.close() } }, TIMEOUT_MS, TimeUnit.MILLISECONDS)
        try { sock.connect() } catch (e: IOException) {
            runCatching { sock.close() }
            throw if (timedOut) IOException("connect timed out") else e
        } finally { kill.cancel(false) }
        Log.i(TAG, "socket up (insecure=$insecure)")
        return sock
    }

    companion object {
        const val TAG = "KonBT"
        const val TIMEOUT_MS = 12_000L
        val SERVICE_UUID: UUID = UUID.fromString("8f1d2a40-5c3b-4e7a-9a10-0c0a11ab0001")
    }
}
