package app.companion.ui

import android.provider.Settings
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

object Deck {
    val bg = Color(0xFF0E0F12)
    val panel = Color(0xFF1A1C21)
    val bezel = Color(0xFF2A2D34)
    val text = Color(0xFFE8E9EC)
    val dim = Color(0xFF8A8F99)
    val accent = Color(0xFF1DB7A6)
    val danger = Color(0xFFE0524D)
}

/** Shared motion tokens. Only transform/opacity are animated with these. */
object Motion {
    const val PRESS_MS = 90
    const val ENTER_MS = 220
    val ease = CubicBezierEasing(0.2f, 0f, 0f, 1f)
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
