package app.companion.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.companion.R
import app.companion.match.MatchModule
import app.companion.match.MatchState
import app.companion.scenery.KitScene
import app.companion.scenery.SceneData
import app.companion.ui.theme.Tokens

class MatchActions(val accept: () -> Unit = {}, val decline: () -> Unit = {}) {
    constructor(m: MatchModule) : this(m::accept, m::decline)
}

enum class Tone { Dim, Calm, Queue, Alert, Ok }

/** What the centre of the page says for a match state. Pure, so it is unit-tested. */
data class LeagueView(val title: String, val sub: String, val tone: Tone)

fun leagueView(m: MatchState): LeagueView = when {
    !m.supported -> LeagueView("Update Kön on your PC", "This PC app is too old", Tone.Dim)
    !m.running -> LeagueView("League isn't running", "Open League on your PC", Tone.Dim)
    m.matchFound -> when (m.response) {
        "Accepted" -> LeagueView("Accepted", "Waiting for the others", Tone.Ok)
        "Declined" -> LeagueView("Declined", "You declined this match", Tone.Dim)
        else -> LeagueView("Match found!", "Accept now, or on your PC", Tone.Alert)
    }
    else -> when (m.phase) {
        "Lobby" -> LeagueView("In lobby", "Start the queue on your PC", Tone.Calm)
        "Matchmaking" -> LeagueView("In queue", "We buzz when a match is found", Tone.Queue)
        "ChampSelect" -> LeagueView("Champion select", "Pick on your PC", Tone.Calm)
        "GameStart", "InProgress", "Reconnect" -> LeagueView("In game", "Game running on your PC", Tone.Ok)
        "WaitingForStats", "PreEndOfGame", "EndOfGame" -> LeagueView("Game over", "Back to idle shortly", Tone.Dim)
        else -> LeagueView("Not in a queue", "Start a game on your PC", Tone.Calm)
    }
}

private fun tint(t: Tone): Color = when (t) {
    Tone.Dim -> Deck.dim; Tone.Calm -> Deck.accent; Tone.Queue -> Tokens.Colors.accentBright; Tone.Alert -> Tokens.Colors.warn; Tone.Ok -> Tokens.Colors.success
}

/** League page: the ruins' arch holds the state; on a ready check it holds Accept, a countdown and a small hold-to-decline. */
@Composable
fun LeaguePage(m: MatchState, a: MatchActions, active: Boolean) {
    val v = leagueView(m)
    KitScene(SceneData.league, active, lightTint = tint(v.tone), lightAlpha = if (m.running) 1f else .35f) { sc ->
        with(sc) { Box(Modifier.anchor("focal"), Alignment.Center) { Centre(m, v, a) } }
    }
}

@Composable
private fun Centre(m: MatchState, v: LeagueView, a: MatchActions) {
    val reduced = rememberReducedMotion()
    Column(Modifier.fillMaxSize().padding(8.dp), Arrangement.Center, Alignment.CenterHorizontally) {
        Text(v.title, color = tint(v.tone), fontWeight = FontWeight.SemiBold, fontSize = 20.sp, maxLines = 1)
        Text(v.sub, color = Deck.dim, fontSize = 12.sp, maxLines = 2, modifier = Modifier.padding(top = 2.dp))
        if (m.canAnswer) {
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.height(52.dp).widthIn(min = 132.dp).semantics { contentDescription = "Accept match"; role = Role.Button }
                    .pressable(onTap = a.accept).clip(CircleShape).background(Tokens.Colors.warn), Alignment.Center) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Ic(R.drawable.ic_check, tint = Tokens.Colors.onAccent, size = 24.dp)
                        Text("Accept", color = Tokens.Colors.onAccent, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    }
                }
                HoldButton(R.drawable.ic_close, "Decline match", a.decline)
            }
            Spacer(Modifier.height(8.dp))
            val left = (m.timer ?: 0).coerceIn(0, TOTAL_S)
            val frac by animateFloatAsState(left / TOTAL_S.toFloat(), if (reduced) snap() else tween(1000, easing = LinearEasing), label = "ready-left")
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${left}s", color = Tokens.Colors.warn, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Box(Modifier.width(120.dp).height(5.dp).clip(CircleShape).background(Deck.bezel)) {
                    Box(Modifier.fillMaxSize().graphicsLayer { scaleX = frac; transformOrigin = TransformOrigin(0f, .5f) }.background(Tokens.Colors.warn))
                }
            }
        }
        m.answerError?.let { Text(if (it == "not-pending") "Too late: the ready check already ended" else "Couldn't reach the League client", color = Deck.danger, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp)) }
    }
}

private const val TOTAL_S = 10 // a League ready check lasts about 10 s
