package app.companion.ui

import androidx.compose.runtime.Composable
import app.companion.R
import app.companion.claude.ClaudeState
import app.companion.match.MatchState
import app.companion.media.MediaState
import app.companion.sounddeck.DeckState

/**
 * Everything a home page can read and do. MainActivity fills it from the live link; DemoActivity and
 * previews fake it. A new page that needs app data adds a field here (with a default, so fakes keep compiling).
 */
class PageHost(
    val deck: DeckState = DeckState(), val deckActions: DeckActions = DeckActions(),
    val media: MediaState = MediaState(), val mediaActions: MediaActions = MediaActions(),
    val garage: GarageState = GarageState(null, null, "0"), val garageActions: GarageActions = GarageActions(),
    val claude: ClaudeState = ClaudeState(),
    val launch: app.companion.launch.LaunchState = app.companion.launch.LaunchState(), val launchActions: LaunchActions = LaunchActions(),
    val match: MatchState = MatchState(), val matchActions: MatchActions = MatchActions(),
)

/**
 * One swipeable home page. [id] is stable (it is persisted and keys the pager), [title] (a string resource) + [icon] show on the
 * garage board, [required] pages cannot be switched off. [content] gets [PageHost] and `active` = on screen
 * (settled or mid-swipe): run animation only while active.
 */
class HomePage(val id: String, @androidx.annotation.StringRes val title: Int, val icon: Int, val required: Boolean = false,
               val content: @Composable (host: PageHost, active: Boolean) -> Unit)

/**
 * The page registry, in swipe order (left to right). To add a page, add one entry here: it joins the pager
 * and gets a toggle on the garage board. Keep the garage last (settings = swipe all the way right).
 */
val HomePages: List<HomePage> = listOf(
    HomePage("club", R.string.page_soundboard, R.drawable.ic_soundboard) { h, active -> ClubPage(h.deck, h.deckActions, active) },
    HomePage("living", R.string.page_spotify, R.drawable.ic_music) { h, active -> LivingPage(h.media, h.mediaActions, active) },
    HomePage("clock", R.string.page_clock, R.drawable.ic_clock) { _, active -> ClockPage(active) },
    HomePage("claude", R.string.page_claude, R.drawable.ic_claude) { h, active -> ClaudePage(h.claude, active) },
    HomePage("launch", R.string.page_launcher, R.drawable.ic_gateway) { h, active -> LaunchPage(h.launch, h.launchActions, active) },
    HomePage("league", R.string.page_league, R.drawable.ic_desktop) { h, active -> LeaguePage(h.match, h.matchActions, active) },
    HomePage("garage", R.string.page_settings, R.drawable.ic_settings, required = true) { h, active -> GaragePage(h.garage, h.garageActions, active) },
)

/** Pages that show in the pager: everything not switched off; required pages always stay. */
fun enabledPages(all: List<HomePage>, disabled: Set<String>): List<HomePage> = all.filter { it.required || it.id !in disabled }
