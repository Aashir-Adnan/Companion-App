package app.companion.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.companion.scenery.visiblePages
import kotlinx.coroutines.launch

class NavItem(val icon: Int, val label: String)

/**
 * The app's three swipeable pages. Each page gets [active] = it is on screen (settled or mid-swipe),
 * so scenery animation runs only there. Nav: small icons + a thin line, bottom centre, no bar.
 */
@Composable
fun HomePager(items: List<NavItem>, state: PagerState, modifier: Modifier = Modifier, page: @Composable (index: Int, active: Boolean) -> Unit) {
    Box(modifier.fillMaxSize()) {
        HorizontalPager(state, Modifier.fillMaxSize(), beyondViewportPageCount = 1, key = { it }) { i ->
            val active by remember(i) { derivedStateOf { i in visiblePages(state.currentPage, state.currentPageOffsetFraction, items.size) } }
            page(i, active)
        }
        MinimalNav(items, state, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 2.dp))
    }
}

private val Cell = 44.dp

@Composable
fun MinimalNav(items: List<NavItem>, state: PagerState, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    val reduced = rememberReducedMotion()
    Box(modifier) {
        Row {
            items.forEachIndexed { i, it ->
                val on = state.currentPage == i
                Box(Modifier.size(Cell, 48.dp).semantics { contentDescription = it.label; role = Role.Tab; selected = on }
                    .pressable(onTap = { scope.launch { if (reduced) state.scrollToPage(i) else state.animateScrollToPage(i) } }), Alignment.Center) {
                    Ic(it.icon, Modifier.graphicsLayer { alpha = if (on) .95f else .42f }, Color.White, 17.dp)
                }
            }
        }
        // thin line under the current page; follows the swipe (draw-phase only)
        Box(Modifier.align(Alignment.BottomStart).padding(bottom = 8.dp).graphicsLayer {
            translationX = (state.currentPage + state.currentPageOffsetFraction) * Cell.toPx() + (Cell - 14.dp).toPx() / 2
        }.size(14.dp, 2.dp).clip(RoundedCornerShape(1.dp)).background(Color.White.copy(alpha = .9f)))
    }
}
