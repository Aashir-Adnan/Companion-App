package app.companion

import android.Manifest
import android.content.Intent
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import app.companion.ui.*
import app.companion.update.UpdateInfo
import app.companion.update.Updater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private val app get() = application as App

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        app.link.start()
        setContent { CompanionTheme { Root() } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Prefer USB as soon as the accessory is attached.
        if (intent.action == UsbManager.ACTION_USB_ACCESSORY_ATTACHED) app.link.restart()
    }

    @Composable
    private fun Root() {
        val link = app.link
        val store = app.store
        val state by link.state.collectAsState()
        var keepAwake by remember { mutableStateOf(store.keepAwake) }
        val btPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
        LaunchedEffect(Unit) { if (Build.VERSION.SDK_INT >= 31 && store.load() != null) btPerm.launch(Manifest.permission.BLUETOOTH_CONNECT) }
        val view = LocalView.current
        SideEffect { view.keepScreenOn = keepAwake && state is LinkState.Connected }

        // Non-blocking update check: on start and every ~6h; failures are silent.
        var update by remember { mutableStateOf<UpdateInfo?>(null) }
        var dismissed by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            while (true) {
                withContext(Dispatchers.IO) { Updater.check(BuildConfig.GITHUB_REPO, BuildConfig.VERSION_NAME) }?.let { update = it }
                delay(6 * 3600_000L)
            }
        }
        val scope = rememberCoroutineScope()
        val ctx = LocalContext.current
        update?.takeIf { !dismissed }?.let { u ->
            AlertDialog(onDismissRequest = { dismissed = true }, title = { Text("Update available") },
                text = { Text("Version ${u.version} is ready.") },
                confirmButton = { TextButton({ dismissed = true; scope.launch(Dispatchers.IO) { runCatching { Updater.downloadAndInstall(ctx, u) } } }) { Text("Update") } },
                dismissButton = { TextButton({ dismissed = true }) { Text("Later") } })
        }

        Surface(Modifier.fillMaxSize(), color = Deck.bg) {
            when (val s = state) {
                LinkState.NotPaired -> PairScreen { store.save(it); link.restart() }
                is LinkState.Connecting -> Center("Connecting to ${store.load()?.name ?: "PC"}…", menu = { UnpairButton(store, link) })
                is LinkState.Failed -> Center(s.reason + "\nRetrying…", menu = { UnpairButton(store, link) })
                is LinkState.Connected -> {
                    val deck by link.soundDeck.state.collectAsState()
                    when (deck.status) {
                        "disabled" -> Center("Turn on External control in SoundDeck settings.", menu = { UnpairButton(store, link) })
                        "not-running" -> Center("SoundDeck is not running on your PC.", menu = { UnpairButton(store, link) })
                        else -> DeckScreen(link.soundDeck) {
                            var open by remember { mutableStateOf(false) }
                            TextButton({ open = true }) { Text("⋮", color = Deck.text) }
                            DropdownMenu(open, { open = false }) {
                                DropdownMenuItem({ Text(if (keepAwake) "Keep screen on: yes" else "Keep screen on: no") }, { keepAwake = !keepAwake; store.keepAwake = keepAwake; open = false })
                                DropdownMenuItem({ Text("Unpair") }, { open = false; store.clear(); link.restart() })
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun Center(text: String, menu: @Composable () -> Unit) {
        Box(Modifier.fillMaxSize()) {
            Text(text, Modifier.align(Alignment.Center).padding(32.dp), color = Deck.dim)
            Box(Modifier.align(Alignment.TopEnd).statusBarsPadding()) { menu() }
        }
    }

    @Composable
    private fun UnpairButton(store: PairingStore, link: ConnectionManager) =
        TextButton({ store.clear(); link.restart() }) { Text("Unpair", color = Deck.dim) }
}
