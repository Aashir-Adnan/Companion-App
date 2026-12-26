package app.companion.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.companion.R
import app.companion.launch.ItemState
import app.companion.launch.LaunchState
import app.companion.ui.theme.Tokens

class LaunchActions(val run: (String) -> Unit = {}, val dismiss: () -> Unit = {})

/** Icon key from the PC catalog -> drawable. Unknown keys draw as a generic app. Only ever a lookup: nothing is executed from it. */
fun launchIcon(key: String): Int = when (key) {
    "spotify", "jam" -> R.drawable.ic_music
    "browser", "link" -> R.drawable.ic_link
    "discord" -> R.drawable.ic_soundboard
    "rocket" -> R.drawable.ic_play
    else -> R.drawable.ic_desktop
}

/** One short line for the status under a tile or the big button. */
fun launchStatus(s: ItemState?, error: String?): String = when (s) {
    ItemState.Launching -> "Starting…"
    ItemState.Launched -> "Opened"
    ItemState.AlreadyRunning -> "Already open"
    ItemState.Failed -> error ?: "Couldn't start"
    null -> ""
}

/**
 * Centre component of the launch page (the scenery behind it comes from the shared scene kit): a big button per preset,
 * small tiles per launcher, per-item launching / launched / failed feedback. Taps send an id from the PC's catalog, nothing else.
 */
@Composable
fun LaunchPanel(st: LaunchState, a: LaunchActions, connected: Boolean = true, modifier: Modifier = Modifier) {
    val busy = st.running != null || !connected
    val title = when {
        !connected -> "PC not connected"
        st.running != null -> "Launching…"
        st.result?.code == "too-fast" -> "One moment…"
        st.result?.ok == false -> "Finished with a problem"
        st.result?.ok == true -> "All set"
        st.presets.isEmpty() && st.launchers.isEmpty() -> "Nothing to launch yet. Add launchers in Kön on the PC."
        else -> ""
    }
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Tokens.Space.md, Alignment.CenterVertically)) {
        Row(horizontalArrangement = Arrangement.spacedBy(Tokens.Space.lg), verticalAlignment = Alignment.CenterVertically) {
            for (p in st.presets) {
                val mine = st.running == p.id
                Column(Modifier.tapIf(enabled = !busy) { a.run(p.id) }.semantics { contentDescription = p.name }, horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(104.dp).clip(CircleShape).background(Deck.panel), contentAlignment = Alignment.Center) {
                        if (mine) Spinner(Modifier.size(40.dp)) else Ic(launchIcon(p.icon), tint = Tokens.Colors.accentBright, size = 44.dp)
                    }
                    Spacer(Modifier.height(Tokens.Space.sm))
                    Text(p.name, color = Deck.text, fontSize = 15.sp)
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Tokens.Space.md)) {
            for (l in st.launchers) {
                val s = st.progress[l.id]
                Column(Modifier.width(96.dp).clip(RoundedCornerShape(Tokens.Radius.lg)).background(Deck.panel).tapIf(enabled = !busy) { a.run(l.id) }.padding(Tokens.Space.md).semantics { contentDescription = l.name },
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    if (s == ItemState.Launching) Spinner(Modifier.size(28.dp)) else Ic(launchIcon(l.icon), tint = when (s) { ItemState.Failed -> Deck.danger; ItemState.Launched, ItemState.AlreadyRunning -> Tokens.Colors.success; else -> Deck.text }, size = 28.dp)
                    Text(l.name, color = Deck.text, fontSize = 12.sp, maxLines = 1)
                    Text(launchStatus(s, st.errors[l.id]), color = if (s == ItemState.Failed) Deck.danger else Deck.dim, fontSize = 10.sp, maxLines = 1, textAlign = TextAlign.Center)
                }
            }
        }
        if (title.isNotEmpty()) Text(title, color = if (st.result?.ok == false) Deck.danger else Deck.dim, fontSize = 13.sp, textAlign = TextAlign.Center)
    }
}

private fun Modifier.tapIf(enabled: Boolean, onClick: () -> Unit): Modifier = if (enabled) clickable(onClick = onClick) else this
