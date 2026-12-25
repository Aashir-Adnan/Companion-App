package app.companion.ui

import android.provider.Settings
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import app.companion.ui.theme.Tokens

object Deck {
    val bg = Tokens.Colors.bg
    val panel = Tokens.Colors.surface
    val bezel = Tokens.Colors.raised
    val text = Tokens.Colors.text
    val dim = Tokens.Colors.dim
    val accent = Tokens.Colors.accent
    val danger = Tokens.Colors.error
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
    MaterialTheme(colorScheme = darkColorScheme(background = Deck.bg, surface = Deck.panel, primary = Deck.accent,
        onBackground = Deck.text, onSurface = Deck.text), content = content)
}
