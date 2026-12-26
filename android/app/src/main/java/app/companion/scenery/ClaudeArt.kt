package app.companion.scenery

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.companion.R

/**
 * Claude monitor sprites: mascot + statues from design/scenery/mascot.py, pedestal + glow from design/scenery/sprites.py. They live inside the
 * claude scene's "focal" rect, whose bottom edge is the ground line; they are not scene layers.
 */
object ClaudeArt {
    /** Avatar = the Claude Code pixel mascot in a chiton + laurel (design/scenery/mascot.py), 72x56, feet on the bottom edge, facing right (mirror for left). */
    val idle = R.drawable.mascot_idle
    val talk = R.drawable.mascot_talk
    val walk = intArrayOf(R.drawable.mascot_walk1, R.drawable.mascot_walk2, R.drawable.mascot_walk3, R.drawable.mascot_walk4)
    val wave = R.drawable.mascot_wave
    val celebrate = R.drawable.mascot_celebrate
    const val AvatarAspect = 72f / 56f
    /** One walk frame per this many ms (4 frames, about two steps a second at 0.06 stage widths/s). */
    const val WalkFrameMs = 140

    /** Statue poses: the mascot in marble, 72x56, feet on the bottom edge: stand it on the pedestal's top centre. */
    val statue = R.drawable.mascot_statue
    val statueRaised = R.drawable.mascot_statue_raised   // waiting: needs you
    val statueChisel = R.drawable.mascot_statue_chisel   // working
    val statueCrack = R.drawable.mascot_statue_crack     // error: overlay drawn on top of any pose, same size
    const val StatueAspect = 72f / 56f
    /** Statue width as a fraction of the pedestal width. */
    const val StatueOnPedestal = .7f

    /** Pedestal 124x64 (top surface 2 units down); the plaque (folder name) sits at [Plaque] as fractions of the pedestal. */
    val pedestal = R.drawable.claude_pedestal
    const val PedestalAspect = 124f / 64f
    val Plaque = Rect(12 / 124f, 19 / 64f, 112 / 124f, 45 / 64f)

    /** White stepped glow (square), tinted by state and drawn behind the statue, centred on its chest. */
    val glow = R.drawable.claude_glow
}

/** Speech bubble with a downward tail at the bottom centre; it stretches to any size. Pad the content by [tail] at the bottom. */
class BubbleShape(private val corner: Dp = 14.dp, val tail: Dp = 9.dp) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val r = with(density) { corner.toPx() }; val t = with(density) { tail.toPx() }
        val body = Path().apply { addRoundRect(RoundRect(0f, 0f, size.width, size.height - t, CornerRadius(r))) }
        val tip = Path().apply { moveTo(size.width / 2 - t, size.height - t - 1); lineTo(size.width / 2, size.height); lineTo(size.width / 2 + t, size.height - t - 1); close() }
        return Outline.Generic(Path.combine(PathOperation.Union, body, tip))
    }
}
