package app.companion.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import app.companion.sounddeck.Board
import app.companion.sounddeck.DeckState
import app.companion.sounddeck.Sound
import app.companion.sounddeck.Voice

/** One preview per designed state (see design/previews/android.html). */
@Composable private fun P(content: @Composable () -> Unit) = CompanionTheme { Box(Modifier.fillMaxSize().then(Modifier)) { androidx.compose.material3.Surface(Modifier.fillMaxSize(), color = Deck.bg) { content() } } }

private val demo = DeckState(boards = listOf(
    Board("a", "Stream", "#F2735B", listOf("Airhorn", "Applause", "Rimshot", "Trombone", "Boom", "Dramatic", "Crickets", "Bruh", "Ding").map { Sound(it, it, "", false) }),
    Board("b", "Memes", "#9B7BF0", listOf(Sound("o", "Oof", "", false))), Board("c", "Intro", "#4FA8F0", emptyList())), activeBoardId = "a")
private val now get() = System.currentTimeMillis()
private const val SPEC = "spec:width=360dp,height=740dp,dpi=420"

@Preview(device = SPEC) @Composable fun PvOnboarding() = P { OnboardingScreen {} }
@Preview(device = SPEC) @Composable fun PvNotPaired() = P { NotPairedScreen({}, {}) }
@Preview(device = SPEC) @Composable fun PvCameraPerm() = P { CameraPermScreen({}, {}) }
@Preview(device = SPEC) @Composable fun PvPairingWait() = P { PairingWaitScreen("Studio-PC") {} }
@Preview(device = SPEC) @Composable fun PvConnecting() = P { ConnectingScreen("Studio-PC", "Bluetooth") {} }
@Preview(device = SPEC) @Composable fun PvConnected() = P { Box { DeckContent(demo, DeckActions()); ConnectedFlash() } }
@Preview(device = SPEC) @Composable fun PvDeckFew() = P { DeckContent(demo.copy(boards = demo.boards + Board("d", "Four", "#9BD84E", listOf("A", "B", "C", "D").map { Sound(it, it, "", false) }), activeBoardId = "d"), DeckActions()) }
@Preview(device = SPEC) @Composable fun PvDeckMany() = P { DeckContent(demo.copy(boards = listOf(Board("m", "Many", "#4FA8F0", (1..30).map { Sound("s$it", "Sound $it", "", false) })), activeBoardId = "m"), DeckActions()) }
@Preview(device = SPEC) @Composable fun PvDeck() = P { DeckContent(demo, DeckActions()) }
@Preview(device = SPEC) @Composable fun PvDeckPlaying() = P { DeckContent(demo.copy(voices = listOf(Voice("Airhorn", now - 800, 2000, false), Voice("Crickets", now - 500, 4000, true))), DeckActions()) }
@Preview(device = SPEC) @Composable fun PvDeckLoading() = P { DeckContent(DeckState(), DeckActions()) }
@Preview(device = SPEC) @Composable fun PvDeckEmpty() = P { DeckContent(demo.copy(activeBoardId = "c"), DeckActions()) }
@Preview(device = SPEC) @Composable fun PvSdDisabled() = P { SdDisabledScreen({}, {}) }
@Preview(device = SPEC) @Composable fun PvSdDown() = P { SdDownScreen({}, {}) }
@Preview(device = SPEC) @Composable fun PvUnreachable() = P { UnreachableScreen("Studio-PC", false, {}, {}) }
@Preview(device = SPEC) @Composable fun PvRejected() = P { UnreachableScreen("Studio-PC", false, {}, {}, onRepair = {}) }
@Preview(device = SPEC) @Composable fun PvBtOff() = P { BtOffScreen({}, {}) }
@Preview(device = SPEC) @Composable fun PvBtPerm() = P { BtPermScreen({}, {}, {}) }
@Preview(device = SPEC) @Composable fun PvUpdateBanner() = P { Box { DeckContent(demo, DeckActions()); UpdateBanner("0.2.0", {}, {}, Modifier.androidx_top()) } }
@Preview(device = SPEC) @Composable fun PvUpdateDialog() = P { Box { DeckContent(demo, DeckActions()); UpdateDialog("0.2.0", {}, {}) } }
@Preview(device = SPEC) @Composable fun PvSettings() = P { SettingsScreen("Studio-PC", "USB", true, "0.1.0", {}, {}, {}, {}) }
@Preview(device = SPEC) @Composable fun PvSettingsEmpty() = P { SettingsScreen(null, null, true, "0.1.0", {}, {}, {}, {}) }
private fun Modifier.androidx_top() = this.then(Modifier.padding(top = 56.dp, start = 12.dp, end = 12.dp))

/** Name -> state, used by the debug DemoActivity (`--es s PvSdDown`) to put any designed state on a real screen. */
val PREVIEWS: Map<String, @Composable () -> Unit> = mapOf(
    "PvOnboarding" to { PvOnboarding() }, "PvNotPaired" to { PvNotPaired() }, "PvCameraPerm" to { PvCameraPerm() }, "PvPairingWait" to { PvPairingWait() },
    "PvConnecting" to { PvConnecting() }, "PvConnected" to { PvConnected() }, "PvDeck" to { PvDeck() }, "PvDeckPlaying" to { PvDeckPlaying() }, "PvDeckFew" to { PvDeckFew() }, "PvDeckMany" to { PvDeckMany() },
    "PvDeckLoading" to { PvDeckLoading() }, "PvDeckEmpty" to { PvDeckEmpty() }, "PvSdDisabled" to { PvSdDisabled() }, "PvSdDown" to { PvSdDown() },
    "PvUnreachable" to { PvUnreachable() }, "PvBtOff" to { PvBtOff() }, "PvRejected" to { PvRejected() }, "PvBtPerm" to { PvBtPerm() }, "PvUpdateBanner" to { PvUpdateBanner() },
    "PvUpdateDialog" to { PvUpdateDialog() }, "PvSettings" to { PvSettings() }, "PvSettingsEmpty" to { PvSettingsEmpty() })
