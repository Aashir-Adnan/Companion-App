package app.companion.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.companion.R

/** Credits (reached from the Settings page): the bundled OFL fonts with their full licence text, and the art sources. */
@Composable
fun CreditsScreen(onClose: () -> Unit) {
    val ctx = LocalContext.current
    var licence by remember { mutableStateOf<Int?>(null) }
    Row(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(12.dp), Arrangement.spacedBy(16.dp)) {
        Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBtn(R.drawable.ic_arrow_right, stringResource(R.string.back), onClose, Modifier.graphicsLayer { scaleX = -1f }, ghost = true, size = 48.dp)
                Engraved(stringResource(R.string.credits), size = 22.sp)
            }
            Engraved(stringResource(R.string.credits_fonts), size = 15.sp, align = TextAlign.Start)
            for ((text, raw) in listOf(R.string.credits_cinzel to R.raw.ofl_cinzel, R.string.credits_alegreya to R.raw.ofl_alegreya)) {
                Prose(stringResource(text), align = TextAlign.Start)
                StoneButton(stringResource(R.string.credits_licence), { licence = raw }, size = 12.sp)
            }
            Engraved(stringResource(R.string.credits_art), size = 15.sp, align = TextAlign.Start)
            Prose(stringResource(R.string.credits_art_body), align = TextAlign.Start)
        }
        licence?.let { id ->
            val text = remember(id) { ctx.resources.openRawResource(id).bufferedReader().use { it.readText() } }
            Stele(Modifier.weight(1.4f).fillMaxHeight()) {
                Prose(text, Modifier.verticalScroll(rememberScrollState()), size = 13.sp, align = TextAlign.Start)
            }
        }
    }
}
