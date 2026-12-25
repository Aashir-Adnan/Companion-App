package app.companion

import app.companion.media.MediaModule
import app.companion.media.dominantColor
import app.companion.proto.Ready
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class MediaModuleTest {
    @Test fun dominantColorIgnoresGreyFrame() {
        val px = IntArray(256) { i -> if (i % 16 in 4..11 && i / 16 in 4..11) 0xFFE86AA8.toInt() else 0xFF808080.toInt() }
        val c = dominantColor(px)
        val r = c shr 16 and 255; val g = c shr 8 and 255; val b = c and 255
        assertTrue("pink wins: $r,$g,$b", r > g + 60 && b > g + 30)
    }

    @Test fun darkCoverIsLiftedSoTheGlowShows() {
        val c = dominantColor(IntArray(256) { 0xFF200810.toInt() })
        assertTrue(maxOf(c shr 16 and 255, c shr 8 and 255, c and 255) >= 170)
    }

    @Test fun stateAndCoverAndCommands() {
        val sent = mutableListOf<JSONObject>()
        val m = MediaModule(decode = { null })
        m.onReady(Ready(listOf("media"), null, "t", 1, JSONObject().put("media", JSONObject().put("status", "connected")))) { sent += it }
        assertTrue(m.state.value.supported)
        m.onMessage(JSONObject("""{"type":"state","available":true,"playing":true,"title":"Neon Tides","artist":"Aria Vale","volume":0.4,"coverId":"ab"}"""))
        with(m.state.value) { assertEquals("Neon Tides", title); assertTrue(playing); assertEquals(0.4f, volume, 1e-6f); assertEquals("ab", coverId) }
        m.toggle(); m.next(); m.setVolume(1.7f)
        assertEquals(listOf("media.toggle", "media.next", "media.volume"), sent.map { it.getString("command") })
        assertEquals(1.0, sent.last().getDouble("value"), 1e-9)
        assertFalse(m.state.value.playing) // optimistic
        m.onDisconnected(); assertFalse(m.state.value.available)
    }

    @Test fun unsupportedOnNonWindowsPc() {
        val m = MediaModule(decode = { null })
        m.onReady(Ready(listOf("media"), null, null, 1, JSONObject().put("media", JSONObject().put("status", "unavailable")))) {}
        assertFalse(m.state.value.supported)
    }
}
