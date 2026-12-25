package app.companion.transport

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbAccessory
import android.hardware.usb.UsbManager
import android.os.Build
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * USB Android Open Accessory: the desktop (USB host) switches the phone into accessory mode;
 * we read/write the bulk pipe via the file descriptor. NOT hardware-tested.
 */
class UsbAccessoryTransport(private val ctx: Context) : Transport {
    override val name = "usb"
    private val usb = ctx.getSystemService(Context.USB_SERVICE) as UsbManager

    fun attached(): UsbAccessory? = usb.accessoryList?.firstOrNull { it.manufacturer == "CompanionApp" && it.model == "Companion" }

    override fun open(): Connection {
        val acc = attached() ?: throw IOException("no USB accessory")
        if (!usb.hasPermission(acc)) requestPermission(acc)
        val pfd = usb.openAccessory(acc) ?: throw IOException("openAccessory failed")
        return StreamConnection(FileInputStream(pfd.fileDescriptor), FileOutputStream(pfd.fileDescriptor)) { pfd.close() }
    }

    private fun requestPermission(acc: UsbAccessory) {
        val action = "app.companion.USB_PERMISSION"
        val latch = CountDownLatch(1)
        val r = object : BroadcastReceiver() { override fun onReceive(c: Context?, i: Intent?) { latch.countDown() } }
        val f = IntentFilter(action)
        if (Build.VERSION.SDK_INT >= 33) ctx.registerReceiver(r, f, Context.RECEIVER_NOT_EXPORTED) else ctx.registerReceiver(r, f)
        try {
            val pi = PendingIntent.getBroadcast(ctx, 0, Intent(action).setPackage(ctx.packageName), PendingIntent.FLAG_MUTABLE)
            usb.requestPermission(acc, pi)
            latch.await(30, TimeUnit.SECONDS)
        } finally { ctx.unregisterReceiver(r) }
        if (!usb.hasPermission(acc)) throw IOException("USB permission denied")
    }
}
