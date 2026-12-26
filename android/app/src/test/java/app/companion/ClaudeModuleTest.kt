package app.companion

import app.companion.claude.*
import app.companion.proto.Ready
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ClaudeModuleTest {
    private fun snap(vararg s: Triple<String, String, String>) = JSONObject().put("type", "state").put("sessions",
        org.json.JSONArray(s.map { (id, st, tool) -> JSONObject().put("id", id).put("name", "proj-$id").put("state", st).put("ageMs", 5000).apply { if (tool.isNotEmpty()) put("tool", tool) else put("tool", JSONObject.NULL) } }))
    private fun ready(status: String? = "listening") = Ready(listOf("claude"), null, "t", 1, JSONObject().apply { status?.let { put("claude", JSONObject().put("status", it)) } })

    @Test fun parsesSessionsAndConvertsAgeToLocalTime() {
        val m = ClaudeModule(clock = { 100_000L })
        m.onReady(ready()) {}
        m.onMessage(snap(Triple("a", "working", "Edit"), Triple("b", "waiting", "")))
        val s = m.state.value.sessions
        assertEquals(listOf(ClaudeKind.Working, ClaudeKind.Waiting), s.map { it.kind })
        assertEquals("Edit", s[0].tool); assertNull(s[1].tool)
        assertEquals(95_000L, s[0].since)
        assertEquals("proj-a", s[0].name)
    }

    @Test fun emptyIsHonestAndUnknownStateFallsBackToIdle() {
        val m = ClaudeModule()
        m.onReady(ready()) {}
        assertTrue(m.state.value.sessions.isEmpty())
        m.onMessage(snap(Triple("a", "whatever", "")))
        assertEquals(ClaudeKind.Idle, m.state.value.sessions[0].kind)
        m.onMessage(JSONObject("""{"type":"state"}""")); assertTrue(m.state.value.sessions.isEmpty())
        m.onMessage(snap(Triple("a", "working", ""))); m.onDisconnected(); assertTrue(m.state.value.sessions.isEmpty())
    }

    @Test fun alertsOnlyOnNewFinishedWaitingError_notOnFirstSnapshot() {
        val got = mutableListOf<ClaudeAlert>()
        val m = ClaudeModule(onAlert = { got += it })
        m.onReady(ready()) {}
        m.onMessage(snap(Triple("a", "finished", ""))) // history on connect: silent
        assertTrue(got.isEmpty())
        m.onMessage(snap(Triple("a", "working", "Bash")))
        m.onMessage(snap(Triple("a", "working", "Edit"))) // same state: silent
        assertTrue(got.isEmpty())
        m.onMessage(snap(Triple("a", "waiting", "")))
        m.onMessage(snap(Triple("a", "waiting", ""))) // no repeat
        m.onMessage(snap(Triple("a", "working", ""), Triple("b", "error", ""))) // new session arriving in error
        m.onMessage(snap(Triple("a", "finished", ""), Triple("b", "error", "")))
        assertEquals(listOf("a" to ClaudeKind.Waiting, "b" to ClaudeKind.Error, "a" to ClaudeKind.Finished), got.map { it.sessionId to it.kind })
        // reconnect: baseline again, so the stale finished state is not announced twice
        m.onDisconnected(); m.onReady(ready()) {}
        m.onMessage(snap(Triple("a", "finished", "")))
        assertEquals(3, got.size)
    }

    @Test fun unavailableWhenPcSaysSo() {
        val m = ClaudeModule()
        m.onReady(ready("unavailable")) {}
        assertFalse(m.state.value.supported)
        m.onReady(ready(null)) {}
        assertTrue(m.state.value.supported)
    }
}
