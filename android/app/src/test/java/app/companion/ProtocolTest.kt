package app.companion

import app.companion.proto.*
import app.companion.transport.StreamConnection
import app.companion.update.Updater
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.*
import java.util.concurrent.Executors

class ProtocolTest {
    private val secret = ByteArray(32) { it.toByte() }

    @Test fun framingRoundTrip() {
        val o = ByteArrayOutputStream()
        Framing.write(o, JSONObject().put("a", "é"))
        val b = o.toByteArray()
        assertEquals(0, b[0].toInt()); assertEquals(b.size - 4, b[3].toInt())
        assertEquals("é", Framing.read(ByteArrayInputStream(b)).getString("a"))
    }

    @Test fun framingRejectsOversize() {
        val b = byteArrayOf(0x7f, 0, 0, 0)
        assertThrows(IOException::class.java) { Framing.read(ByteArrayInputStream(b)) }
        assertThrows(IOException::class.java) { Framing.write(ByteArrayOutputStream(), JSONObject().put("x", "a".repeat(Framing.MAX_FRAME))) }
    }

    @Test fun framingTruncatedIsEof() {
        assertThrows(EOFException::class.java) { Framing.read(ByteArrayInputStream(byteArrayOf(0, 0, 0, 9, 1))) }
    }

    /** Fake companion on piped streams; returns the phone-side connection. */
    private fun companion(companionSecret: ByteArray, goodMac: Boolean = true): StreamConnection {
        val toPhone = PipedOutputStream(); val phoneIn = PipedInputStream(toPhone, 1 shl 16)
        val toComp = PipedOutputStream(); val compIn = PipedInputStream(toComp, 1 shl 16)
        Executors.newSingleThreadExecutor().execute {
            try {
                val nonce = B64.enc(ByteArray(16) { 7 })
                Framing.write(toPhone, JSONObject().put("module", "core").put("type", "challenge").put("nonce", nonce))
                val auth = Framing.read(compIn)
                if (auth.getString("mac") != Handshake.hmac(companionSecret, nonce)) { toPhone.close(); return@execute } // wrong auth => close
                val mac = Handshake.hmac(companionSecret, auth.getString("nonce")) + if (goodMac) "" else "x"
                Framing.write(toPhone, JSONObject().put("module", "core").put("type", "ready").put("mac", mac)
                    .put("modules", org.json.JSONArray(listOf("sounddeck"))).put("sounddeck", JSONObject().put("status", "disabled")))
            } catch (_: IOException) {}
        }
        return StreamConnection(phoneIn, toComp)
    }

    @Test fun handshakeOk() {
        val c = companion(secret)
        val r = Handshake.client(c.input, c.output, secret)
        assertEquals(listOf("sounddeck"), r.modules); assertEquals("disabled", r.sounddeckStatus)
    }

    @Test fun handshakeWrongSecretRejected() {
        val c = companion(ByteArray(32) { 99 })
        assertThrows(IOException::class.java) { Handshake.client(c.input, c.output, secret) } // companion closes on bad auth
    }

    @Test fun handshakeBadCompanionMacRejected() {
        val c = companion(secret, goodMac = false)
        assertThrows(AuthFailed::class.java) { Handshake.client(c.input, c.output, secret) }
    }

    @Test fun unknownModulesIgnored() {
        var got = 0
        val m = object : Module { override val name = "sounddeck"; override fun onMessage(msg: JSONObject) { got++ } }
        val s = Session(StreamConnection(ByteArrayInputStream(ByteArray(0)), ByteArrayOutputStream()), mapOf("sounddeck" to m))
        s.dispatch(JSONObject().put("module", "spotify").put("type", "x"))
        s.dispatch(JSONObject().put("module", "sounddeck").put("type", "event"))
        assertEquals(1, got)
    }

    @Test fun versionCompare() {
        assertTrue(Updater.isNewer("v1.2.0", "1.1.9"))
        assertTrue(Updater.isNewer("1.10.0", "1.9.0"))
        assertFalse(Updater.isNewer("v1.0.0", "1.0.0"))
        assertFalse(Updater.isNewer("1.0.0-rc1", "1.0.0"))
        assertTrue(Updater.isNewer("1.0.0", "1.0.0-rc1"))
        assertTrue(Updater.isNewer("2", "1.9.9"))
    }

    @Test fun releaseParse() {
        val j = """{"tag_name":"v0.2.0","assets":[{"name":"a.txt","browser_download_url":"u1"},{"name":"app.apk","browser_download_url":"u2"}]}"""
        assertEquals("u2", Updater.parse(j)!!.apkUrl)
        assertNull(Updater.parse("""{"tag_name":"v1","assets":[]}"""))
    }

    @Test fun pairingParse() {
        val q = """{"v":1,"name":"PC","bt":"AA:BB:CC:DD:EE:FF","secret":"${B64.enc(secret)}"}"""
        assertEquals("AA:BB:CC:DD:EE:FF", app.companion.Pairing.parse(q)!!.bt)
        assertNull(app.companion.Pairing.parse("""{"v":1,"secret":"AAAA"}"""))
        assertNull(app.companion.Pairing.parse("nope"))
    }
}
