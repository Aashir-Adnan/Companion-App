package app.companion.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import app.companion.*
import app.companion.R
import app.companion.media.MediaState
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
private const val SPEC = "spec:width=800dp,height=360dp,dpi=420"

@Preview(device = SPEC) @Composable fun PvNotPaired() = P { NotPairedScreen({}, {}) }
@Preview(device = SPEC) @Composable fun PvCameraPerm() = P { CameraPermScreen({}, {}) }
@Preview(device = SPEC) @Composable fun PvPairingWait() = P { PairingWaitScreen("Studio-PC") {} }
@Preview(device = SPEC) @Composable fun PvConnected() = P { Box { ClubPage(demo, DeckActions(), false); ConnectedFlash() } }
@Preview(device = SPEC) @Composable fun PvDeckFew() = P { ClubPage(demo.copy(boards = demo.boards + Board("d", "Four", "#9BD84E", listOf("A", "B", "C", "D").map { Sound(it, it, "", false) }), activeBoardId = "d"), DeckActions(), false) }
@Preview(device = SPEC) @Composable fun PvDeckMany() = P { ClubPage(demo.copy(boards = listOf(Board("m", "Many", "#4FA8F0", (1..30).map { Sound("s$it", "Sound $it", "", false) })), activeBoardId = "m"), DeckActions(), false) }
@Preview(device = SPEC) @Composable fun PvDeck() = P { ClubPage(demo, DeckActions(), false) }
@Preview(device = SPEC) @Composable fun PvDeckPlaying() = P { ClubPage(demo.copy(voices = listOf(Voice("Airhorn", now - 800, 2000, false), Voice("Crickets", now - 500, 4000, true))), DeckActions(), false) }
@Preview(device = SPEC) @Composable fun PvDeckLoading() = P { ClubPage(DeckState(), DeckActions(), false) }
@Preview(device = SPEC) @Composable fun PvDeckEmpty() = P { ClubPage(demo.copy(activeBoardId = "c"), DeckActions(), false) }
@Preview(device = SPEC) @Composable fun PvUpdateBanner() = P { Box { ClubPage(demo, DeckActions(), false); UpdateBanner("0.2.0", {}, {}, Modifier.align(androidx.compose.ui.Alignment.TopEnd).androidx_top()) } }
@Preview(device = SPEC) @Composable fun PvUpdateDialog() = P { Box { ClubPage(demo, DeckActions(), false); UpdateDialog("0.2.0", {}, {}) } }
@Preview(device = SPEC) @Composable fun PvSettings() = P { GaragePage(GarageState("Studio-PC", "Bluetooth", "0.1.0"), GarageActions(), false) }
/** The board with the planned pages registered (stand-in icons): how it scales past four pages. */
@Preview(device = SPEC) @Composable fun PvGarageMany() = P { GaragePage(GarageState("Studio-PC", "Bluetooth", "0.4.1", disabled = setOf("launcher", "living")), GarageActions(), false,
    HomePages.dropLast(1) + listOf("clock" to "Clock", "claude" to "Claude monitor", "launcher" to "Launcher", "match" to "League").map { (id, t) -> HomePage(id, t, R.drawable.ic_desktop) { _, _ -> } } + HomePages.last()) }
@Preview(device = SPEC) @Composable fun PvMedia() = P { LivingPage(MediaState(available = true, playing = true, title = "Neon Tides", artist = "Aria Vale", volume = .6f, glow = 0xFFE86AA8.toInt()), MediaActions(), false) }
@Preview(device = SPEC) @Composable fun PvMediaUnsupported() = P { LivingPage(MediaState(supported = false), MediaActions(), false) }
@Preview(device = SPEC) @Composable fun PvSettingsEmpty() = P { GaragePage(GarageState(null, null, "0.1.0"), GarageActions(), false) }
/** A kit scene with no page component: the stage art the clock/claude/league sessions build on. */
@Composable fun PvScene(id: String) = P { app.companion.scenery.KitScene(app.companion.scenery.SceneData.scenes.getValue(id), true) }
/** The launcher scene with a sample gateway carousel (the launcher session owns the real entries and logic). */
@Composable fun PvLauncherCarousel() = P {
    val names = listOf("Discord", "Browser", "Spotify", "Jam link", "Steam")
    app.companion.scenery.KitScene(app.companion.scenery.SceneData.launcher, true) { sc ->
        with(sc) {
            app.companion.scenery.GatewayCarousel(names.size, Modifier.anchor("focal"), desc = { names[it] }, onAdd = {},
                addContent = { Ic(R.drawable.ic_plus, tint = Deck.text) }) { i ->
                androidx.compose.foundation.layout.Column(horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
                    Ic(R.drawable.ic_desktop, tint = Deck.text, size = 22.dp)
                    androidx.compose.material3.Text(names[i], color = Deck.text, fontSize = 11.sp, maxLines = 1)
                }
            }
        }
    }
}
private fun Modifier.androidx_top() = this.then(Modifier.padding(top = 56.dp, start = 12.dp, end = 12.dp))

/** Name -> state, used by the debug DemoActivity (`--es s PvSdDown`) to put any designed state on a real screen. */

private val stageRows = { link: LinkState, bt: Boolean, perm: Boolean, sd: String? -> buildChecklist("Studio-PC", true, bt, perm, link, sd) }
private val conn = LinkState.Connected("bluetooth", app.companion.proto.Ready(emptyList(), null, null, null, org.json.JSONObject()))
@Preview(device = SPEC) @Composable fun PvChecklistConnecting() = P { ChecklistScreen("Studio-PC", stageRows(LinkState.Connecting("bluetooth"), true, true, null), {}, {}) }
@Preview(device = SPEC) @Composable fun PvChecklistBtOff() = P { ChecklistScreen("Studio-PC", stageRows(LinkState.Connecting("bluetooth"), false, true, null), {}, {}) }
@Preview(device = SPEC) @Composable fun PvChecklistPerm() = P { ChecklistScreen("Studio-PC", stageRows(LinkState.Connecting("bluetooth"), true, false, null), {}, {}) }
@Preview(device = SPEC) @Composable fun PvChecklistNoPc() = P { ChecklistScreen("Studio-PC", stageRows(LinkState.Failed("Can't reach the PC", "bluetooth: connect timed out"), true, true, null), {}, {}) }
@Preview(device = SPEC) @Composable fun PvChecklistRepair() = P { ChecklistScreen("Studio-PC", stageRows(LinkState.Failed("Pairing rejected. Pair again.", null, Stage.SecureLink, true), true, true, null), {}, {}) }
@Preview(device = SPEC) @Composable fun PvChecklistSdOff() = P { ChecklistScreen("Studio-PC", stageRows(conn, true, true, "disabled"), {}, {}) }
@Preview(device = SPEC) @Composable fun PvChecklistSdDown() = P { ChecklistScreen("Studio-PC", stageRows(conn, true, true, "not-running"), {}, {}) }
@Preview(device = SPEC) @Composable fun PvGuide() = P { GuideScreen(false, false, {}, {}, {}, {}) }
@Preview(device = SPEC) @Composable fun PvGuidePerms() = P { GuideScreen(true, false, {}, {}, {}, {}) }

val PREVIEWS: Map<String, @Composable () -> Unit> = mapOf<String, @Composable () -> Unit>(
    "PvNotPaired" to { PvNotPaired() },
    "PvGarageMany" to { PvGarageMany() },
    "PvCameraPerm" to { PvCameraPerm() },
    "PvPairingWait" to { PvPairingWait() },
    "PvConnected" to { PvConnected() },
    "PvDeckFew" to { PvDeckFew() },
    "PvDeckMany" to { PvDeckMany() },
    "PvDeck" to { PvDeck() },
    "PvDeckPlaying" to { PvDeckPlaying() },
    "PvDeckLoading" to { PvDeckLoading() },
    "PvDeckEmpty" to { PvDeckEmpty() },
    "PvUpdateBanner" to { PvUpdateBanner() },
    "PvUpdateDialog" to { PvUpdateDialog() },
    "PvSettings" to { PvSettings() },
    "PvSettingsEmpty" to { PvSettingsEmpty() },
    "PvChecklistConnecting" to { PvChecklistConnecting() },
    "PvChecklistBtOff" to { PvChecklistBtOff() },
    "PvChecklistPerm" to { PvChecklistPerm() },
    "PvChecklistNoPc" to { PvChecklistNoPc() },
    "PvChecklistRepair" to { PvChecklistRepair() },
    "PvChecklistSdOff" to { PvChecklistSdOff() },
    "PvChecklistSdDown" to { PvChecklistSdDown() },
    "PvGuide" to { PvGuide() },
    "PvGuidePerms" to { PvGuidePerms() },
    "PvLauncherCarousel" to { PvLauncherCarousel() }) + listOf("clock", "claude", "launcher", "league").associate { id -> "PvScene_$id" to @Composable { PvScene(id) } }
