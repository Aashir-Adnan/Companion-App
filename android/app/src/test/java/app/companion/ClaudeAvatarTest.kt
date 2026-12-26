package app.companion

import app.companion.claude.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class ClaudeAvatarTest {
    private fun seq(vararg v: Float): Rand { var i = 0; return Rand { v[i++ % v.size] } }
    private fun lcg(seed: Long): Rand { var s = seed; return Rand { s = (s * 6364136223846793005L + 1442695040888963407L); ((s ushr 40) and 0xFFFFFF) / 16777216f } }
    private val bank = (1..5).map { Quote("q$it", null) }
    private fun s(id: String, k: ClaudeKind, since: Long = 0, name: String = id) = ClaudeSession(id, name, k, null, since)

    @Test fun quoteBankFileParsesAndIsCodeThemed() {
        val q = parseQuotes(File("src/main/res/raw/claude_quotes.txt").readText())
        assertTrue(q.size >= 20)
        assertEquals(q.size, q.map { it.text }.toSet().size) // no duplicates
        assertTrue(q.all { it.text.isNotBlank() && it.text.length <= 90 && !it.text.contains("|") })
        assertTrue(q.none { it.by != null }) // only original lines now: nothing to misattribute
        assertEquals(listOf(Quote("a", null), Quote("b c", "X")), parseQuotes("# c\n\na\n b c | X \n"))
    }

    @Test fun walksStayInBoundsAndHopsAreReal() {
        val a = ClaudeAvatar(bank, lcg(7), lo = .1f, hi = .9f)
        var t = 0L; var moved = 0f; var prev = a.state().x; var walks = 0; var turns = 0; var pauses = 0
        repeat(20_000) { // ~5.5 min at 60 fps-ish
            t += 16; val st = a.step(t)
            assertTrue("x=${st.x}", st.x in 0.1f..0.9f)
            assertTrue(st.facing == 1 || st.facing == -1)
            moved += kotlin.math.abs(st.x - prev); prev = st.x
            when (st.mode) { AvatarMode.Walking -> walks++; AvatarMode.Turning -> turns++; else -> pauses++ }
        }
        assertTrue("walks=$walks turns=$turns pauses=$pauses", walks > 0 && turns > 0 && pauses > 0)
        assertTrue("moved $moved", moved > 1f)
    }

    @Test fun speedIsBoundedEvenAfterAStalledClock() {
        val a = ClaudeAvatar(bank, seq(.99f, .01f), speed = .06f)
        a.step(0); var t = 0L; var x0 = a.state().x
        repeat(50) { t += 16; a.step(t) }
        t += 60_000; val x1 = a.state().x; a.step(t)
        assertTrue(kotlin.math.abs(a.state().x - x1) <= .06f * .25f + 1e-4f)
    }

    @Test fun standsStillWhenReducedMotionButStillSpeaks() {
        val a = ClaudeAvatar(bank, lcg(3), still = true)
        val x = a.state().x; var t = 0L
        repeat(2_000) { t += 16; assertEquals(x, a.step(t).x, 0f) }
        a.tap(t); assertNotNull(a.step(t + 1).speech)
        assertNull(a.step(t + ClaudeAvatar.SPEECH_MS + 20).speech)
    }

    @Test fun quoteNeverRepeatsBackToBackAndCoversTheBank() {
        val a = ClaudeAvatar(bank, lcg(11)); var prev: String? = null; val seen = mutableSetOf<String>()
        repeat(2_000) { i ->
            a.tap(i * 10L); val q = a.step(i * 10L + 1).speech!!.quote.text
            assertNotEquals(prev, q); prev = q; seen += q
        }
        assertEquals(bank.map { it.text }.toSet(), seen)
        // extremes of the random source still pick a valid, different quote
        for (r in listOf(0f, .9999999f)) { val b = ClaudeAvatar(bank, Rand { r }); b.tap(0); val f = b.step(1).speech!!.quote; b.tap(2); assertNotEquals(f, b.step(3).speech!!.quote) }
        val one = ClaudeAvatar(listOf(Quote("only", null)), lcg(1)); one.tap(0); one.tap(1); assertEquals("only", one.step(2).speech!!.quote.text)
        val none = ClaudeAvatar(emptyList(), lcg(1)); none.tap(0); assertNull(none.step(1).speech)
    }

    @Test fun talkingWavingAndCelebratingHoldHimInPlace() {
        val a = ClaudeAvatar(bank, lcg(5), centreX = .5f); var t = 0L
        repeat(300) { t += 16; a.step(t) }
        a.tap(t); val x = a.step(t + 1).x
        repeat(100) { t += 16; assertEquals(x, a.step(t).x, 0f) } // 1.6 s of speech
        t = 10_000; a.step(t); a.attention(ClaudeKind.Waiting)
        val w = a.step(t + 16); assertEquals(Reaction.Wave, w.reaction); assertEquals(if (w.x < .5f) 1 else -1, w.facing)
        a.attention(ClaudeKind.Working); assertEquals(Reaction.None, a.step(t + 32).reaction)
        a.celebrate(t + 40); assertEquals(Reaction.Celebrate, a.step(t + 41).reaction)
        a.attention(ClaudeKind.Waiting); assertEquals(Reaction.Celebrate, a.step(t + 42).reaction) // celebration is not cut short
        assertEquals(Reaction.Wave, a.step(t + 40 + ClaudeAvatar.CELEBRATE_MS + 1).reaction) // attention was set during the party, so the wave resumes
    }

    @Test fun carouselFollowsFocusUntilSwipedThenReturns() {
        var now = 0L
        val c = StatueCarousel { now }
        assertNull(c.view(emptyList()).centreSession)
        val ss = listOf(s("b", ClaudeKind.Working, 5, "beta"), s("a", ClaudeKind.Finished, 1, "alpha"), s("c", ClaudeKind.Waiting, 2, "gamma"))
        var v = c.view(ss)
        assertEquals(listOf("a", "b", "c"), v.ordered.map { it.id }) // stable order, not focus order
        assertEquals("c", v.centreSession?.id); assertEquals(listOf("b", "a"), v.left.map { it.id }); assertTrue(v.right.isEmpty())
        v = c.swipe(ss, -1); assertEquals("b", v.centreSession?.id)
        v = c.swipe(ss, -5); assertEquals("a", v.centreSession?.id) // stops at the end
        v = c.swipe(ss, +1); assertEquals("b", v.centreSession?.id)
        now += StatueCarousel.PIN_MS - 1; assertEquals("b", c.view(ss).centreSession?.id)
        now += 1; assertEquals("c", c.view(ss).centreSession?.id) // back to focus
        c.swipe(ss, -1); c.release(); assertEquals("c", c.view(ss).centreSession?.id)
        c.swipe(ss, -1); assertEquals("c", c.view(ss.filter { it.id != "b" }).centreSession?.id) // picked session ended
    }
}
