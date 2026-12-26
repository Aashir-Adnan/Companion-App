package app.companion.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.companion.R
import app.companion.ui.theme.Tokens.Greek as G
import kotlin.random.Random

/**
 * Greek component kit (approved 2026-12-26). Every surface is a weathered [Face] (marble, bronze, terracotta, black-figure, olive,
 * slate) and every label is [Engraved] into its own face in Cinzel; sentences use [Prose] in Alegreya. Weathering is static and
 * flat (drawn once per size, never animated). Same palette and names as design/web/greek-tokens.css (--g-*).
 */
object Fonts {
    val Head = FontFamily(Font(R.font.cinzel_bold, FontWeight.Bold))
    val Body = FontFamily(Font(R.font.alegreya_regular, FontWeight.Normal), Font(R.font.alegreya_bold, FontWeight.Bold))
}

/** A carved or cast surface: [fill], engraved [ink] (AA on fill), the engraving's light lower lip [hi] and dark upper lip [lo], worn [edge], grain [fleck]. */
enum class Face(val fill: Color, val ink: Color, val hi: Color, val lo: Color, val edge: Color, val fleck: Color) {
    Marble(G.marble, G.eng, Color.White.copy(alpha = .7f), Color(0x8C281C12), G.marble3, Color(0x477D6F5E)),          // 7.8:1
    Bronze(G.bronzeFace, G.onBronze, Color(0x8CFFDEAA), Color(0x80000000), G.bronze, Color(0x473E2612)),               // 4.8:1
    Terra(G.terra, G.onTerra, Color.White.copy(alpha = .45f), Color(0x8C281C12), G.terraDk, Color(0x405A2716)),        // 4.6:1
    Figure(G.figure, G.onFigure, Color(0x47FFD2AA), Color(0xCC000000), Color(0xFF120C09), Color(0x33E9A074)),          // 7.6:1
    Olive(G.olive, G.onOlive, Color(0x47FFD2AA), Color(0xCC000000), Color(0xFF3E4A2E), Color(0x332A1D17)),             // 4.9:1
    Slate(Color(0xFF3E3833), Color(0xFFE6C48C), Color(0x47FFD2AA), Color(0xCC000000), Color(0xFF221E1B), Color(0x33E6C48C)), // dark stone tablets, 7.0:1
}

/** Chipped-corner block outline (same polygon as --g-chip). */
val ChipShape = GenericShape { s, _ ->
    val d = 1.6f * (s.minDimension / 60f).coerceIn(2f, 5f)
    moveTo(0f, d * 1.25f); lineTo(d * 1.25f, 0f); lineTo(s.width - d * 2.2f, 0f); lineTo(s.width, d * 1.7f)
    lineTo(s.width, s.height - d); lineTo(s.width - d, s.height); lineTo(d * 1.7f, s.height); lineTo(0f, s.height - d * 2f); close()
}

/**
 * Paints [face] as weathered stone/cast metal: flat fill, grain flecks, one hairline crack in the right third (never through a centred
 * label), a lichen patch low left (stone only), a worn lower edge and a lit top lip. [seed] varies the pattern per block.
 */
fun Modifier.stone(face: Face, seed: Int = 0, chipped: Boolean = true, weathered: Boolean = true): Modifier =
    (if (chipped) clip(ChipShape) else this).background(face.fill).drawWithCache {
        val r = Random(seed * 31 + face.ordinal)
        val u = density
        val n = if (weathered) ((size.width * size.height) / (u * u * 180f)).toInt().coerceIn(4, 160) else 0
        val flecks = List(n) { Triple(Offset(r.nextFloat() * size.width, r.nextFloat() * size.height), (.6f + r.nextFloat() * .9f) * u, r.nextFloat()) }
        val crack = Path().apply {
            var x = size.width * (.7f + r.nextFloat() * .2f); var y = 0f
            moveTo(x, y); repeat(5) { x += (r.nextFloat() - .5f) * 7f * u; y += (4f + r.nextFloat() * 5f) * u; lineTo(x, y) }
        }
        val lichen = face == Face.Marble && size.height > 30 * u && r.nextFloat() < .7f
        val lx = size.width * (.04f + r.nextFloat() * .2f)
        onDrawBehind {
            for ((o, rad, k) in flecks) drawOval(if (face == Face.Bronze && k < .12f) Color(0x4D6F9C8A) else face.fleck, o, Size(rad * 2f, rad * 1.2f))
            if (weathered && size.height > 20 * u) drawPath(crack, face.edge.copy(alpha = .55f), style = Stroke(.8f * u))
            if (lichen) { drawOval(Color(0xD9C9B25A), Offset(lx, size.height - 9 * u), Size(10 * u, 5 * u)); drawOval(Color(0xD97D9A52), Offset(lx + 7 * u, size.height - 8 * u), Size(8 * u, 4 * u)) }
            drawRect(face.hi.copy(alpha = face.hi.alpha * .8f), Offset.Zero, Size(size.width, 1.5f * u))
            drawRect(face.edge, Offset(0f, size.height - 4 * u), Size(size.width, 4 * u))
        }
    }

/**
 * A label cut into [face]: Cinzel bold in the face's ink, a dark upper lip and a light lower lip. One line, centred, ellipsised.
 * Readable from 11sp up on every face (contrast in the [Face] comments).
 */
@Composable
fun Engraved(text: String, face: Face = Face.Marble, modifier: Modifier = Modifier, size: TextUnit = 14.sp, maxLines: Int = 1,
             align: TextAlign = TextAlign.Center, ink: Color = face.ink) = Box(modifier) {
    val base = TextStyle(fontFamily = Fonts.Head, fontWeight = FontWeight.Bold, fontSize = size, letterSpacing = .04.em, textAlign = align,
        lineHeight = size * 1.2f)
    Text(text, Modifier.clearAndSetSemantics {}.offset { IntOffset(0, (1.dp.toPx()).toInt().coerceAtLeast(1)) }, style = base.copy(color = face.hi),
        maxLines = maxLines, overflow = TextOverflow.Ellipsis)
    Text(text, style = base.copy(color = ink, shadow = Shadow(face.lo, Offset(0f, -1.2f), 0f)), maxLines = maxLines, overflow = TextOverflow.Ellipsis)
}

/** An icon cut into [face]: same two lips as [Engraved]. */
@Composable
fun EngIc(icon: Int, face: Face = Face.Marble, modifier: Modifier = Modifier, size: androidx.compose.ui.unit.Dp = 24.dp, ink: Color = face.ink) = Box(modifier) {
    Ic(icon, Modifier.offset(y = 1.dp), face.hi, size)
    Ic(icon, Modifier.offset(y = (-.5).dp), face.lo, size)
    Ic(icon, tint = ink, size = size)
}

/** A sentence (hints, explanations, popovers): Alegreya, not engraved (long Cinzel caps read badly). */
@Composable
fun Prose(text: String, modifier: Modifier = Modifier, color: Color = G.ink, size: TextUnit = 15.sp, align: TextAlign = TextAlign.Center, maxLines: Int = Int.MAX_VALUE) =
    Text(text, modifier, color = color, fontFamily = Fonts.Body, fontSize = size, lineHeight = size * 1.3f, textAlign = align, maxLines = maxLines, overflow = TextOverflow.Ellipsis)

/** A block button with its own engraved label (and optional icon); 48dp touch floor, press = shared scale feedback. */
@Composable
fun StoneButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, face: Face = Face.Marble, icon: Int? = null, seed: Int = label.hashCode(), size: TextUnit = 14.sp) =
    Row(modifier.heightIn(min = 48.dp).semantics(mergeDescendants = true) { role = Role.Button }.pressable(onTap = onClick).stone(face, seed)
        .padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
        icon?.let { EngIc(it, face, size = 18.dp) }
        Engraved(label, face, size = size)
    }

/** Tabula ansata: a plaque with dovetail ears, [face] block in the middle; [content] sits centred on the plaque. */
@Composable
fun Tabula(modifier: Modifier = Modifier, face: Face = Face.Marble, seed: Int = 7, content: @Composable RowScope.() -> Unit) =
    Row(modifier.height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
        Ear(face, left = true)
        Row(Modifier.weight(1f, fill = false).fillMaxHeight().stone(face, seed, chipped = false).padding(horizontal = 14.dp, vertical = 8.dp),
            Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally), Alignment.CenterVertically, content)
        Ear(face, left = false)
    }

@Composable
private fun Ear(face: Face, left: Boolean) = Box(Modifier.width(18.dp).fillMaxHeight().drawWithCache {
    val p = Path().apply { if (left) { moveTo(size.width, 0f); lineTo(0f, size.height / 2); lineTo(size.width, size.height) } else { moveTo(0f, 0f); lineTo(size.width, size.height / 2); lineTo(0f, size.height) }; close() }
    onDrawBehind { drawPath(p, face.edge) }
})

/** A stele: the dialog card (marble slab with a worn base). */
@Composable
fun Stele(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.stone(Face.Marble, 11).padding(20.dp), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally, content)

/** A round coin/plate with an engraved [icon]: checklist states, orbs, transport chips. */
@Composable
fun Coin(icon: Int, face: Face, modifier: Modifier = Modifier, iconSize: androidx.compose.ui.unit.Dp = 24.dp, desc: String? = null) =
    Box(modifier.then(if (desc != null) Modifier.semantics { contentDescription = desc } else Modifier)
        .clip(androidx.compose.foundation.shape.CircleShape).background(face.edge).padding(3.dp)
        .clip(androidx.compose.foundation.shape.CircleShape).stone(face, icon, chipped = false), Alignment.Center) { EngIc(icon, face, size = iconSize) }
