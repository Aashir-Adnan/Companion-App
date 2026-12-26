package app.companion

import app.companion.media.MediaModule
import app.companion.proto.*
import app.companion.transport.Lan
import app.companion.transport.NetFail
import app.companion.transport.StreamConnection
import app.companion.transport.TcpTransport
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.*
import java.net.InetAddress
import java.util.Collections
import kotlin.concurrent.thread

private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
private fun unhex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
private fun await(ms: Long = 8000, what: String, cond: () -> Boolean) {
    val end = System.currentTimeMillis() + ms
    while (!cond()) { if (System.currentTimeMillis() > end) fail("timed out: $what"); Thread.sleep(20) }
}

class CryptoTest {
    @Test fun hkdfMatchesRfc5869Case1() {
        val okm = Crypto.hkdf(ByteArray(22) { 0x0b }, unhex("000102030405060708090a0b0c"), unhex("f0f1f2f3f4f5f6f7f8f9"), 42)
        assertEquals("3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865", hex(okm))
    }

    /** Same vector as the desktop's protocol crate (interop_vector): both sides produce identical bytes. */
    @Test fun interopWithDesktop() {
        val cn = "A".repeat(22); val pn = "B".repeat(22)
        val s = Sealer(Crypto.keys(ByteArray(32) { 1 }, cn, pn).first)
        s.seal("x".toByteArray())
        assertEquals("0000001741fb9991f0cc208524a995b05c77af9e45c52f2b8a7e5a", hex(s.seal("""{"a":1}""".toByteArray())))
        assertEquals("L47f5Pr3Ojl4KK9yc4AtfZSezxZETbgW2a6TpTBj-AQ", Handshake.hmac(ByteArray(32) { 1 }, Crypto.authMsg(cn, pn)))
    }

    private fun pair(): Pair<Sealer, () -> Opener> { val (k, _) = Crypto.keys(ByteArray(32) { 5 }, "c", "p"); return Sealer(k) to { Opener(k) } }
    private fun Opener.open(f: ByteArray) = open(f.copyOfRange(0, 4), f.copyOfRange(4, f.size))

    @Test fun tamperedReplayedReorderedRejected() {
        val (seal, opener) = pair()
        val f0 = seal.seal("zero".toByteArray()); val f1 = seal.seal("one".toByteArray())
        assertFalse(String(f0, Charsets.ISO_8859_1).contains("zero"))
        assertThrows(IntegrityFailed::class.java) { opener().open(f0.clone().also { it[6] = (it[6].toInt() xor 1).toByte() }) } // tampered body
        assertThrows(IntegrityFailed::class.java) { opener().open(f0.clone().also { it[3] = (it[3].toInt() xor 1).toByte() }) } // tampered length (AAD)
        assertThrows(IntegrityFailed::class.java) { opener().open(f1) } // reordered
        val o = opener()
        assertEquals("zero", String(o.open(f0))); assertEquals("one", String(o.open(f1)))
        assertThrows(IntegrityFailed::class.java) { o.open(f0) } // replayed
        // the other direction's key does not open it (no reflection)
        assertThrows(IntegrityFailed::class.java) { Opener(Crypto.keys(ByteArray(32) { 5 }, "c", "p").second).open(f0) }
    }

    private val secret = ByteArray(32) { 9 }

    @Test fun v2HandshakeEncryptsAndWrongSecretFails() {
        val d = FakeDesktop(secret); val l = d.Listener("wifi")
        val c = l.transport().open()
        val h = Handshake.connect(c.input, c.output, secret, requireSecure = true)
        assertTrue(h.ready.encrypted && h.ready.ack); assertNotNull(h.seal)
        assertEquals("state", Framing.read(c.input, h.open).getString("type")) // later frames come through the channel
        val c2 = l.transport().open()
        assertThrows(IOException::class.java) { Handshake.connect(c2.input, c2.output, ByteArray(32) { 1 }, requireSecure = true) }
        d.close()
    }

    /** A PC that offers no encryption (a v0.4.x desktop, or someone on the Wi-Fi stripping the offer). */
    private fun legacyPc(): StreamConnection {
        val toPhone = PipedOutputStream(); val phoneIn = PipedInputStream(toPhone, 1 shl 16)
        val toPc = PipedOutputStream(); val pcIn = PipedInputStream(toPc, 1 shl 16)
        thread(isDaemon = true) { runCatching {
            Framing.write(toPhone, JSONObject().put("module", "core").put("type", "challenge").put("nonce", "AAAA"))
            val a = Framing.read(pcIn)
            Framing.write(toPhone, JSONObject().put("module", "core").put("type", "ready").put("mac", Handshake.hmac(secret, a.getString("nonce"))))
        } }
        return StreamConnection(phoneIn, toPc)
    }

    @Test fun legacyHandshakeRefusedWhenSecureRequiredAllowedOnBluetooth() {
        val c = legacyPc()
        assertThrows(AuthFailed::class.java) { Handshake.connect(c.input, c.output, secret, requireSecure = true) }
        val b = legacyPc()
        assertFalse(Handshake.connect(b.input, b.output, secret, requireSecure = false).ready.encrypted)
    }
}

class LanTest {
    @Test fun advertNamesMatchThePairedPc() {
        assertEquals("Studio PC", Lan.plainName("Studio\\032PC (2)"))
        assertTrue(Lan.matches("studio-pc", "Studio-PC")); assertTrue(Lan.matches("Studio-PC (3)", "Studio-PC"))
        assertFalse(Lan.matches("Other-PC", "Studio-PC"))
    }

    @Test fun onlyLanAddressesAreUsed() {
        for (ok in listOf("192.168.1.4", "10.1.2.3", "172.20.0.9", "169.254.1.1", "fd00::1", "fe80::1")) assertTrue(ok, Lan.inScope(InetAddress.getByName(ok)))
        for (no in listOf("8.8.8.8", "100.64.1.1", "2001:db8::1")) assertFalse(no, Lan.inScope(InetAddress.getByName(no)))
        assertEquals(41731, Lan.parse("192.168.1.4:41731")!!.port)
        assertNull(Lan.parse("8.8.8.8:41731")); assertNull(Lan.parse("nope")); assertNull(Lan.parse("192.168.1.4:0")); assertNull(Lan.parse(null))
    }

    @Test fun pairingQrWithAndWithoutWifiHint() {
        val sec = B64.enc(ByteArray(32))
        assertEquals(41731, Pairing.parse("""{"v":1,"name":"PC","bt":"AA:BB:CC:DD:EE:FF","secret":"$sec","lan":41731}""")!!.lan)
        assertNull(Pairing.parse("""{"v":1,"name":"PC","bt":"AA:BB:CC:DD:EE:FF","secret":"$sec"}""")!!.lan) // v0.4 QR still pairs
        assertNull(Pairing.parse("""{"v":1,"name":"PC","bt":"","secret":"$sec","lan":99999}""")!!.lan)
        val st = PairingStore(fakePrefs())
        st.save(Pairing("PC", "", ByteArray(32), lan = 41731)); st.lanLast = "192.168.1.9:41731"
        assertEquals(41731, st.load()!!.lan); assertEquals("192.168.1.9:41731", st.lanLast)
        st.clear(); assertNull(st.lanLast)
    }
}

class OutboxTest {
    private class Wire { val frames = Collections.synchronizedList(ArrayList<JSONObject>()); var broken = false }
    private fun session(w: Wire, ob: Outbox): Session {
        val out = object : OutputStream() {
            val buf = ByteArrayOutputStream()
            override fun write(b: Int) { if (w.broken) throw IOException("gone"); buf.write(b) }
            override fun write(b: ByteArray, off: Int, len: Int) { if (w.broken) throw IOException("gone"); buf.write(b, off, len) }
            override fun flush() { val b = buf.toByteArray(); buf.reset(); if (b.isNotEmpty()) w.frames += Framing.read(ByteArrayInputStream(b)) }
        }
        return Session(StreamConnection(ByteArrayInputStream(ByteArray(0)), out), emptyMap(), ob)
    }
    private fun cmd(n: Int) = JSONObject().put("type", "command").put("command", "c$n")

    @Test fun unackedCommandsReplayOnTheNextLinkWithTheSameMid() {
        var t = 0L
        val ob = Outbox(ttlMs = 10_000) { t }
        val w1 = Wire(); val s1 = session(w1, ob)
        ob.attach(s1, acks = true)
        ob.send("media", cmd(1)); ob.send("media", cmd(2))
        val mids = w1.frames.map { it.getString("mid") }
        assertEquals(2, mids.toSet().size)
        ob.acked(mids[0]); ob.detach(s1)
        ob.send("media", cmd(3)) // no link: waits
        val w2 = Wire(); ob.attach(session(w2, ob), acks = true)
        assertEquals(listOf("c2", "c3"), w2.frames.map { it.getString("command") }) // in order, acked one not resent
        assertEquals(mids[1], w2.frames[0].getString("mid")) // same mid: the PC drops it if c2 already ran
        assertEquals(2, ob.pending())
    }

    @Test fun writeFailureKeepsTheCommandAndStaleOnesExpire() {
        var t = 0L
        val ob = Outbox(ttlMs = 1000) { t }
        val w = Wire().apply { broken = true }; val s = session(w, ob)
        ob.attach(s, acks = true)
        ob.send("media", cmd(1)) // link dying: not lost
        assertEquals(1, ob.pending())
        t = 2000; ob.detach(s)
        ob.attach(session(Wire(), ob), acks = true) // too late: dropped, not fired seconds later
        assertEquals(0, ob.pending()); assertEquals(1, ob.dropped)
    }

    @Test fun oldDesktopWithoutAcksGetsPlainCommandsOnce() {
        val ob = Outbox()
        val w = Wire(); ob.attach(session(w, ob), acks = false)
        ob.send("media", cmd(1))
        assertFalse(w.frames[0].has("mid")) // v0.4 desktops would pass an unknown field upstream
        assertEquals(0, ob.pending())
    }
}

class FailoverTest {
    private val secret = ByteArray(32) { 3 }
    private val ctx = object : android.content.ContextWrapper(null) {}

    private fun manager(d: FakeDesktop, vararg ls: FakeDesktop.Listener): Pair<ConnectionManager, MutableList<LinkState>> {
        val st = PairingStore(fakePrefs()); st.save(Pairing("Studio-PC", "AA:BB:CC:DD:EE:FF", secret))
        val cm = ConnectionManager(ctx, st, graceMs = 3000, failbackMs = 200)
        cm.transportsFor = { ls.map { it.transport() } }
        val seen = Collections.synchronizedList(ArrayList<LinkState>())
        thread(isDaemon = true) { var last: LinkState? = null; while (true) { val s = cm.state.value; if (s !== last) { seen += s; last = s }; Thread.sleep(2) } }
        cm.start()
        return cm to seen
    }
    private fun ConnectionManager.via() = (state.value as? LinkState.Connected)?.via

    @Test fun wifiDropsMidCommandFallsBackToBluetoothRunsOnce() {
        val d = FakeDesktop(secret); val wifi = d.Listener("wifi"); val bt = d.Listener("bluetooth")
        val (cm, seen) = manager(d, wifi, bt)
        await(what = "wifi first") { cm.via() == "wifi" }
        await(what = "media state") { cm.media.state.value.available }
        // the PC goes off the Wi-Fi exactly while the command is in flight: it never ran there
        d.cut = { t, _ -> if (t == "wifi") { wifi.down(); FakeDesktop.Cut.BeforeRun } else FakeDesktop.Cut.None }
        val from = seen.size
        cm.media.next()
        await(what = "bluetooth") { cm.via() == "bluetooth" }
        await(what = "command ran") { d.executed.size == 1 }
        Thread.sleep(300)
        assertEquals("ran once", 1, d.executed.size)
        await(what = "acked") { cm.outbox.pending() == 0 }
        assertTrue("checklist must not flash during a quick switch", seen.drop(from).all { it is LinkState.Connected })
        assertTrue("module state kept across the switch", cm.media.state.value.title.isNotEmpty())
        d.close()
    }

    @Test fun ackLostAfterTheCommandRanIsNotRunTwice() {
        val d = FakeDesktop(secret); val wifi = d.Listener("wifi"); val bt = d.Listener("bluetooth")
        val (cm, _) = manager(d, wifi, bt)
        await(what = "wifi") { cm.via() == "wifi" }
        d.cut = { t, _ -> if (t == "wifi") { wifi.down(); FakeDesktop.Cut.AfterRunBeforeAck } else FakeDesktop.Cut.None }
        cm.media.next()
        await(what = "bluetooth") { cm.via() == "bluetooth" }
        await(what = "replay acked") { cm.outbox.pending() == 0 } // replayed on Bluetooth, PC acked the duplicate
        assertEquals(1, d.executed.size)
        d.close()
    }

    @Test fun movesBackToWifiWhenItReturnsWithoutResettingModules() {
        val d = FakeDesktop(secret); val wifi = d.Listener("wifi").apply { down() }; val bt = d.Listener("bluetooth")
        val (cm, seen) = manager(d, wifi, bt)
        await(what = "bluetooth") { cm.via() == "bluetooth" }
        await(what = "media state") { cm.media.state.value.available }
        val from = seen.size
        wifi.up()
        await(what = "failback to wifi") { cm.via() == "wifi" }
        assertTrue("never left Connected during failback", seen.drop(from).all { it is LinkState.Connected })
        assertTrue(cm.media.state.value.available)
        cm.media.next()
        await(what = "ran over wifi") { d.executed.size == 1 }
        d.close()
    }

    @Test fun noLinkShowsTheBluetoothFailureWithAWifiNote() {
        val d = FakeDesktop(secret); val wifi = d.Listener("wifi").apply { down() }; val bt = d.Listener("bluetooth").apply { down() }
        val (cm, _) = manager(d, wifi, bt)
        await(what = "failed") { cm.state.value is LinkState.Failed }
        val f = cm.state.value as LinkState.Failed
        assertEquals(Stage.Computer, f.stage); assertNull(f.wifi); assertEquals("Not found on Wi-Fi", f.note)
        d.close()
    }
}

/**
 * End to end against the real desktop core (companiond --mock) over loopback TCP. Run:
 *   desktop/target/debug/companiond --mock --dev-tcp 41800 --no-lan   (prints DEV PAIRING json)
 *   KON_E2E_PAIRING='<that json + "tcp":"127.0.0.1:41800">' ./gradlew --offline testDebugUnitTest --tests '*MockDesktopE2eTest*'
 * Skipped when KON_E2E_PAIRING is not set.
 */
class MockDesktopE2eTest {
    @Test fun encryptedSessionAckedCommandsAndMedia() {
        val json = System.getenv("KON_E2E_PAIRING"); assumeTrue("KON_E2E_PAIRING not set", json != null)
        val p = Pairing.parse(json!!)!!
        val media = MediaModule(); val ob = Outbox()
        val (h, port) = p.tcp!!.split(":")
        val s = Session(TcpTransport(h, port.toInt()).open(), mapOf("media" to media), ob)
        val r = s.handshake(p.secret, requireSecure = true)
        assertTrue(r.encrypted); assertTrue(r.ack); assertEquals(2, r.protocol)
        thread(isDaemon = true) { runCatching { s.pump {} } }
        await(what = "media state") { media.state.value.title == "Neon Tides" }
        media.next()
        await(what = "next track") { media.state.value.title == "Paper Lanterns" }
        await(what = "acked") { ob.pending() == 0 }
        s.close()
        // the legacy handshake is refused over TCP by the real desktop
        val c = TcpTransport(h, port.toInt()).open()
        assertThrows(IOException::class.java) {
            val ch = Framing.read(c.input)
            Framing.write(c.output, JSONObject().put("module", "core").put("type", "auth").put("nonce", B64.enc(ByteArray(16))).put("mac", Handshake.hmac(p.secret, ch.getString("nonce"))))
            Framing.read(c.input)
        }
    }
}
