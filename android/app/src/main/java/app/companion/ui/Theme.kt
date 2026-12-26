package app.companion.ui

import android.provider.Settings
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import app.companion.ui.theme.Tokens

/** App palette, Greek theme: marble wall ground, ink text, bronze accent, olive ok, terracotta danger (see GreekKit.kt). */
object Deck {
    val bg = Tokens.Greek.wall
    val panel = Tokens.Greek.marble
    val bezel = Tokens.Greek.marble2
    val text = Tokens.Greek.ink
    val dim = Tokens.Greek.dim
    val accent = Tokens.Greek.bronzeFace
    val hi = Tokens.Greek.bronze       // accent ink on marble (5.3:1)
    val onAccent = Tokens.Greek.onBronze
    val ok = Tokens.Greek.olive
    val warn = Tokens.Greek.ochre
    val danger = Tokens.Greek.terraDk
}

/** Shared motion tokens (generated). Only transform/opacity are animated with these. */
object Motion {
    const val PRESS_MS = Tokens.Motion.DurFast
    const val ENTER_MS = Tokens.Motion.DurMed
    val ease = Tokens.Motion.easeOut
    fun <T> spec(reduced: Boolean, ms: Int = PRESS_MS): AnimationSpec<T> = if (reduced) snap() else tween(ms, easing = ease)
}

@Composable
fun rememberReducedMotion(): Boolean {
    val ctx = LocalContext.current
    return remember { Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
}

@Composable
fun CompanionTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = lightColorScheme(background = Deck.bg, surface = Deck.panel, primary = Deck.hi, onPrimary = Deck.panel,
        onBackground = Deck.text, onSurface = Deck.text), content = content)
}
