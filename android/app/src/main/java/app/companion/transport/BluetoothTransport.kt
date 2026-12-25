package app.companion.transport

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.Context
import java.io.IOException
import java.util.UUID

/** Secure RFCOMM client to the BT MAC from the pairing QR. Needs BLUETOOTH_CONNECT on API 31+ and the OS-level BT bond/pairing. */
class BluetoothTransport(private val ctx: Context, private val mac: String) : Transport {
    override val name = "bluetooth"

    @SuppressLint("MissingPermission") // checked by the caller (MainActivity requests it)
    override fun open(): Connection {
        val adapter = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
            ?: throw IOException("no Bluetooth")
        if (!adapter.isEnabled) throw IOException("Bluetooth off")
        val dev = adapter.getRemoteDevice(mac.uppercase())
        adapter.cancelDiscovery()
        val sock = dev.createRfcommSocketToServiceRecord(SERVICE_UUID)
        try { sock.connect() } catch (e: IOException) { runCatching { sock.close() }; throw e }
        return StreamConnection(sock.inputStream, sock.outputStream) { sock.close() }
    }

    companion object { val SERVICE_UUID: UUID = UUID.fromString("8f1d2a40-5c3b-4e7a-9a10-0c0a11ab0001") }
}
