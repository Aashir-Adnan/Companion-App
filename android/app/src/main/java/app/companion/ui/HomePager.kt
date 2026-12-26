package app.companion.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import app.companion.scenery.visiblePages

/**
 * Connected home: the enabled registry pages, swipe only (no nav bar, no indicator). Pages are keyed by id,
 * so switching one off on the garage board keeps you on the page you were looking at.
 */
@Composable
fun HomeScreen(host: PageHost, pages: List<HomePage>, initialPage: Int = 0) {
    val current = rememberUpdatedState(pages)
    val state = rememberPagerState(initialPage) { current.value.size } // reads the live list: a captured count would index past the end
    // Keep the page on screen when the list changes under it (a page before it switched off).
    var shownId by remember { mutableStateOf(pages.getOrNull(initialPage)?.id) }
    LaunchedEffect(state.settledPage) { shownId = current.value.getOrNull(state.settledPage)?.id }
    LaunchedEffect(pages.map { it.id }) {
        val i = pages.indexOfFirst { it.id == shownId }
        if (i >= 0 && i != state.currentPage) state.scrollToPage(i)
    }
    HorizontalPager(state, Modifier.fillMaxSize(), beyondViewportPageCount = 1, key = { current.value[it].id }) { i ->
        val active by remember(i) { derivedStateOf { i in visiblePages(state.currentPage, state.currentPageOffsetFraction, current.value.size) } }
        current.value.getOrNull(i)?.content?.invoke(host, active)
    }
}
