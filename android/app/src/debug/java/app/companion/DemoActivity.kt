package app.companion

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.Surface
import app.companion.sounddeck.*
import app.companion.ui.*

/**
 * Debug-only: the deck with fake data and many playing pads, for frame-time measurement (adb shell am start -n app.companion/.DemoActivity).
 * `--es s <Name>` renders one designed state instead (Name = a Pv* preview in ui/Previews.kt, e.g. PvSdDown) for screenshots.
 */
class DemoActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pv = intent.getStringExtra("s")?.let { PREVIEWS[it] }
        if (pv != null) { setContent { pv() }; return }
        val sounds = (1..24).map { Sound("s$it", "Sound $it", "", false) }
        val t = System.currentTimeMillis()
        val st = DeckState(boards = listOf(Board("a", "Stream", "#F2735B", sounds), Board("b", "Memes", "#9B7BF0", sounds.take(3))), activeBoardId = "a",
            voices = sounds.take(9).mapIndexed { i, s -> Voice(s.id, t, 4000L + i * 700, i % 2 == 0) })
        setContent { CompanionTheme { Surface(color = Deck.bg) { DeckContent(st, DeckActions()) } } }
    }
}
