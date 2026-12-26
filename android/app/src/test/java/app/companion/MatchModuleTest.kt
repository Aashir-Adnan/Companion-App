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

    @Test fun answersOnlyOnTapAndOnlyWhilePending() {
        val sent = mutableListOf<JSONObject>()
        val m = MatchModule()
        m.onReady(Ready(listOf("match"), null, "t", 1, JSONObject().put("match", JSONObject().put("status", "connected")))) { sent += it }
        m.accept(); m.decline()                       // no ready check: nothing sent
        m.onMessage(st(true, "Matchmaking")); m.accept()
        assertTrue(sent.isEmpty())
        m.onMessage(st(true, "ReadyCheck", """{"state":"InProgress","timer":7.0,"response":"None"}"""))
        assertTrue(sent.isEmpty())                    // a match found never answers by itself
        m.accept()
        assertEquals(listOf("match.accept"), sent.map { it.getString("command") })
        m.onMessage(st(true, "ReadyCheck", """{"state":"InProgress","timer":6.0,"response":"Accepted"}"""))
        m.accept(); m.decline()                       // already answered
        assertEquals(1, sent.size)
        m.onMessage(JSONObject("""{"type":"result","command":"match.accept","ok":false,"code":"not-pending"}"""))
        assertEquals("not-pending", m.state.value.answerError)
        m.onMessage(st(true, "ReadyCheck", """{"state":"InProgress","timer":0.0,"response":"None"}"""))
        m.decline(); assertEquals(1, sent.size)       // timer ran out
    }
}

class LeagueViewTest {
    private fun v(running: Boolean, phase: String, resp: String? = null, timer: Int? = null, supported: Boolean = true) =
        app.companion.ui.leagueView(app.companion.match.MatchState(supported, running, phase, timer, resp))

    @Test fun honestStatesNotErrors() {
        assertEquals(app.companion.R.string.lg_closed_t, v(false, "None").title)
        assertEquals(app.companion.R.string.lg_update_t, v(false, "None", supported = false).title)
        assertEquals(app.companion.R.string.lg_queue_t, v(true, "Matchmaking").title)
        assertEquals(app.companion.R.string.lg_found_t, v(true, "ReadyCheck", "None", 8).title)
        assertEquals(app.companion.R.string.lg_accepted_t, v(true, "ReadyCheck", "Accepted", 6).title)
        assertEquals(app.companion.R.string.lg_game_t, v(true, "InProgress").title)
        assertEquals(app.companion.R.string.lg_over_t, v(true, "EndOfGame").title)
        assertEquals(app.companion.R.string.lg_idle_t, v(true, "None").title)
    }

    @Test fun pageIsRegisteredBeforeGarageAndFakeableWithDefaults() {
        val ids = app.companion.ui.HomePages.map { it.id }
        assertEquals(ids.size - 2, ids.indexOf("league"))
        assertEquals("league", app.companion.ui.HomePages.first { it.id == "league" }.id)
    }
}
