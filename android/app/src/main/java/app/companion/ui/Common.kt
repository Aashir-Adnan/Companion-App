package app.companion.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput

/** Shared press feedback (scale on press, transform only, interruptible). [onDown]/[onUp] fire on touch down / up. */
@Composable
fun Modifier.pressable(onDown: () -> Unit = {}, onUp: () -> Unit = {}, onTap: (() -> Unit)? = null): Modifier {
    var down by remember { mutableStateOf(false) }
    val reduced = rememberReducedMotion()
    val s by animateFloatAsState(if (down) 0.96f else 1f, Motion.spec(reduced), label = "press")
    val d = rememberUpdatedState(onDown); val u = rememberUpdatedState(onUp); val t = rememberUpdatedState(onTap)
    return this.graphicsLayer { scaleX = s; scaleY = s }.pointerInput(Unit) {
        detectTapGestures(onPress = {
            down = true; d.value()
            val ok = try { tryAwaitRelease() } finally { down = false; u.value() }
            if (ok) t.value?.invoke()
        })
    }
}
