package app.companion

import app.companion.launch.ItemState
import app.companion.launch.LaunchModule
import app.companion.proto.Ready
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class LaunchModuleTest {
    private val catalog = """{"type":"catalog","presets":[{"id":"session","name":"Start session","icon":"rocket","items":["discord","spotify"]}],
        "launchers":[{"id":"discord","name":"Discord","icon":"discord"},{"id":"spotify","name":"Spotify","icon":"spotify"},{"name":"no id"}]}"""

    private fun ready(sent: MutableList<JSONObject>) = LaunchModule().also {
        it.onReady(Ready(listOf("launch"), null, "t", 1, JSONObject())) { m -> sent += m }
        it.onMessage(JSONObject(catalog))
    }

    @Test fun parsesCatalogSkippingBrokenEntries() {
        val m = ready(mutableListOf())
        with(m.state.value) {
            assertEquals(listOf("discord", "spotify"), launchers.map { it.id })
            assertEquals(listOf("discord", "spotify"), presets.single().items)
            assertEquals("rocket", presets.single().icon)
        }
    }

    @Test fun runsOnlyIdsFromTheCatalogAndSendsNothingElse() {
        val sent = mutableListOf<JSONObject>()
        val m = ready(sent)
        m.run("C:\\Windows\\notepad.exe"); m.run("https://evil.example")
        assertTrue(sent.isEmpty())
        m.run("session")
        assertEquals(1, sent.size)
        assertEquals(setOf("type", "command", "id", "req"), sent[0].keys().asSequence().toSet())
        assertEquals("launch.run", sent[0].getString("command"))
        assertEquals("session", sent[0].getString("id"))
        m.run("discord") // one at a time
        assertEquals(1, sent.size)
    }

    @Test fun tracksProgressAndResult() {
        val sent = mutableListOf<JSONObject>()
        val m = ready(sent)
        m.run("session")
        val r = sent[0].getString("req")
        m.onMessage(JSONObject("""{"type":"progress","req":"$r","id":"session","item":"discord","state":"launching","error":null}"""))
        assertEquals(ItemState.Launching, m.state.value.progress["discord"])
        m.onMessage(JSONObject("""{"type":"progress","req":"$r","id":"session","item":"discord","state":"launched","error":null}"""))
        m.onMessage(JSONObject("""{"type":"progress","req":"$r","id":"session","item":"spotify","state":"failed","error":"nope"}"""))
        m.onMessage(JSONObject("""{"type":"progress","req":"999","id":"x","item":"spotify","state":"launched"}""")) // stale: ignored
        assertEquals(ItemState.Failed, m.state.value.progress["spotify"])
        assertEquals("nope", m.state.value.errors["spotify"])
        assertEquals("session", m.state.value.running)
        m.onMessage(JSONObject("""{"type":"result","req":"$r","id":"session","ok":false,"code":"failed"}"""))
        assertNull(m.state.value.running)
        assertEquals("failed", m.state.value.result?.code)
        m.dismissResult()
        assertNull(m.state.value.result)
    }

    @Test fun disconnectUnblocksTheButton() {
        val m = ready(mutableListOf())
        m.run("session")
        m.onDisconnected()
        assertNull(m.state.value.running)
    }

    @Test fun gatewayEditingSendsOnlyOfferIdsAndLinks() {
        val sent = mutableListOf<JSONObject>()
        val m = ready(sent)
        m.add("app-notes") // not offered yet: ignored
        m.requestOffers()
        assertEquals("launch.offers", sent.last().getString("command"))
        m.onMessage(JSONObject("""{"type":"offers","req":"o1","items":[{"id":"app-notes","name":"Notes","icon":"app"},{"name":"broken"}]}"""))
        assertEquals(listOf("app-notes"), m.state.value.offers?.map { it.id })
        val n = sent.size
        m.add("C:\\evil.exe"); m.remove("C:\\evil.exe"); m.move("nope", 1)
        assertEquals(n, sent.size)
        m.add("app-notes")
        assertEquals(setOf("type", "command", "req", "offer"), sent.last().keys().asSequence().toSet())
        m.addLink("https://example.com/x", "Ex")
        assertEquals("launch.addlink", sent.last().getString("command")); assertEquals("Ex", sent.last().getString("name"))
        m.remove("discord"); assertEquals("discord", sent.last().getString("id"))
        m.move("discord", 9); assertEquals(1, sent.last().getInt("dir"))
        m.onMessage(JSONObject("""{"type":"result","req":"o4","op":"addlink","ok":false,"code":"rejected","error":"Only https"}"""))
        assertEquals("Only https", m.state.value.lastOp?.error)
        assertNull(m.state.value.result) // an edit result never looks like a run result
        m.clearOp(); assertNull(m.state.value.lastOp)
    }
}
