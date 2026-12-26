package app.companion

import app.companion.match.MatchModule
import app.companion.proto.Ready
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class MatchModuleTest {
    private fun st(running: Boolean, phase: String, ready: String? = null) =
        JSONObject("""{"type":"state","running":$running,"phase":"$phase","ready":${ready ?: "null"}}""")

    @Test fun alertsOnceWhenReadyCheckStartsAndClearsWhenItEnds() {
        var found = 0; var over = 0
        val m = MatchModule({ found++ }, { over++ })
        m.onReady(Ready(listOf("match"), null, "t", 1, JSONObject().put("match", JSONObject().put("status", "connected")))) {}
        assertTrue(m.state.value.supported)
        m.onMessage(st(true, "Matchmaking")); assertEquals(0, found)
        m.onMessage(st(true, "ReadyCheck", """{"state":"InProgress","timer":7.2,"response":"None"}"""))
        assertEquals(1, found); assertTrue(m.state.value.matchFound); assertEquals(8, m.state.value.timer)
        m.onMessage(st(true, "ReadyCheck", """{"state":"InProgress","timer":6.0,"response":"Accepted"}"""))
        assertEquals(1, found); assertEquals("Accepted", m.state.value.response); assertEquals(0, over)
        m.onMessage(st(true, "ChampSelect")); assertEquals(1, over); assertNull(m.state.value.timer)
    }

    @Test fun leagueClosedAndLinkLossAreStatesNotErrors() {
        var over = 0
        val m = MatchModule({}, { over++ })
        m.onMessage(st(true, "ReadyCheck"))
        m.onMessage(st(false, "None"))
        assertFalse(m.state.value.running); assertEquals(1, over)
        m.onMessage(st(true, "ReadyCheck")); m.onDisconnected()
        assertFalse(m.state.value.matchFound); assertEquals(2, over)
    }

    @Test fun oldPcWithoutTheModuleIsUnsupported() {
        val m = MatchModule()
        m.onReady(Ready(listOf("sounddeck"), null, "t", 1, JSONObject())) {}
        assertFalse(m.state.value.supported)
    }
}
