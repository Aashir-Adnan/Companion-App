package app.companion

import android.graphics.Bitmap
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.Surface
import app.companion.claude.*
import app.companion.match.MatchState
import app.companion.media.MediaState
import app.companion.media.dominantColor
import app.companion.sounddeck.*
import app.companion.ui.*
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf

/**
 * Debug-only: the connected home with fake data (12 pads, 4 playing; a track on the TV) for screenshots and
 * frame-time measurement: adb shell am start -n app.companion/.DemoActivity [--ei page 0|1|2].
 * `--es s <Name>` renders one designed state instead (Name = a Pv* preview in ui/Previews.kt, e.g. PvSdDown).
 */
class DemoActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Real connected path without the QR: `--es pair '<pairing json with "tcp":"127.0.0.1:41800">'` (adb reverse tcp:41800 tcp:41800).
        intent.getStringExtra("pair")?.let { j ->
            Pairing.parse(j)?.let { (application as App).store.run { save(it); onboarded = true } }
            startActivity(android.content.Intent(this, MainActivity::class.java)); finish(); return
        }
        val pv = intent.getStringExtra("s")?.let { PREVIEWS[it] }
        if (pv != null) { setContent { pv() }; return }
        val names = listOf("Airhorn", "Applause", "Rimshot", "Trombone", "Boom", "Dramatic", "Crickets", "Bruh", "Ding", "Laugh", "Drumroll", "Tada")
        val sounds = names.map { Sound(it, it, "", false) }
        val t = System.currentTimeMillis()
        val deck = DeckState(boards = listOf(Board("a", "Stream", "#F2735B", sounds), Board("b", "Memes", "#9B7BF0", sounds.take(3))), activeBoardId = "a",
            voices = sounds.take(4).mapIndexed { i, s -> Voice(s.id, t, 4000L + i * 700, i % 2 == 0) })
        val cover = Bitmap.createBitmap(160, 160, Bitmap.Config.ARGB_8888).apply { // pink-to-violet stand-in cover
            for (y in 0 until 160) for (x in 0 until 160) setPixel(x, y, android.graphics.Color.rgb(232 - x / 3, 106 + y / 4, 168 + x / 4)) }
        val px = IntArray(160 * 160).also { cover.getPixels(it, 0, 160, 0, 0, 160, 160) }
        val media = MediaState(available = true, playing = true, title = "Neon Tides", artist = "Aria Vale", volume = .62f, cover = cover, glow = dominantColor(px))
        val now = System.currentTimeMillis()
        val claude = ClaudeState(sessions = listOf(ClaudeSession("1", "Companion-App", ClaudeKind.Working, "Edit", now - 71_000), ClaudeSession("2", "sound-deck-studio", ClaudeKind.Waiting, null, now - 24_000),
            ClaudeSession("3", "website", ClaudeKind.Finished, null, now - 300_000)).let { if (intent.getBooleanExtra("noclaude", false)) emptyList() else it })
        val matchDemo = when (intent.getStringExtra("match")) { // --es match closed|queue|found|accepted|game
            "closed" -> MatchState(); "queue" -> MatchState(running = true, phase = "Matchmaking"); "game" -> MatchState(running = true, phase = "InProgress")
            "accepted" -> MatchState(running = true, phase = "ReadyCheck", timer = 6, response = "Accepted")
            else -> MatchState(running = true, phase = "ReadyCheck", timer = 8, response = "None")
        }
        setContent {
            var off by remember { mutableStateOf(setOf<String>()) }
            val g = GarageState("Aashir-PC", "Bluetooth", BuildConfig.VERSION_NAME, disabled = off)
            val launch = app.companion.launch.LaunchState(launchers = listOf(app.companion.launch.LaunchItem("discord", "Discord", "discord"), app.companion.launch.LaunchItem("browser", "Browser", "browser"), app.companion.launch.LaunchItem("spotify", "Spotify", "spotify")))
            val host = PageHost(deck, DeckActions(), media, MediaActions(), g, GarageActions(setPage = { id, on -> off = if (on) off - id else off + id }), claude = claude, launch = launch, match = matchDemo, matchActions = MatchActions())
            CompanionTheme { Surface(color = Deck.bg) { HomeScreen(host, enabledPages(HomePages, off), intent.getIntExtra("page", 0)) } }
        }
    }
}
