package app.companion

import android.graphics.Bitmap
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.Surface
import app.companion.media.MediaState
import app.companion.media.dominantColor
import app.companion.sounddeck.*
import app.companion.ui.*

/**
 * Debug-only: the connected home with fake data (12 pads, 4 playing; a track on the TV) for screenshots and
 * frame-time measurement: adb shell am start -n app.companion/.DemoActivity [--ei page 0|1|2] [--ez keep true].
 * `--es s <Name>` renders one designed state instead (Name = a Pv* preview in ui/Previews.kt, e.g. PvSdDown).
 */
class DemoActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
        val g = GarageState("Aashir-PC", "Bluetooth", intent.getBooleanExtra("keep", true), BuildConfig.VERSION_NAME)
        setContent { CompanionTheme { Surface(color = Deck.bg) { HomeScreen(deck, DeckActions(), media, MediaActions(), g, GarageActions(), intent.getIntExtra("page", 0)) } } }
    }
}
