package app.companion

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.hardware.usb.UsbManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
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
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) // the screen stays on while the app is in front (no setting)
        setContent { CompanionTheme { Root() } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Prefer USB as soon as the accessory is attached.
        if (intent.action == UsbManager.ACTION_USB_ACCESSORY_ATTACHED) app.link.restart()
    }

    private enum class Page { Main, Settings, Pair, Guide, Credits }

    @Composable
    private fun Root() {
        val link = app.link
        val store = app.store
        val ctx = LocalContext.current
        val scope = rememberCoroutineScope()
        val state by link.state.collectAsState()
        var disabled by remember { mutableStateOf(store.disabledPages) }
        var onboarded by remember { mutableStateOf(store.onboarded) }
        var page by remember { mutableStateOf(Page.Main) }
        var justPaired by remember { mutableStateOf(false) }
        var flash by remember { mutableStateOf(false) }
        var permTick by remember { mutableIntStateOf(0) } // bump to re-check BT permission/adapter
        val camPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { permTick++ }
        var askedBt by remember { mutableStateOf(false) }
        androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) { permTick++; if (link.state.value is LinkState.Failed) link.restart() }
        DisposableEffect(Unit) { // Bluetooth switched on/off from the shade: refresh the checklist and reconnect
            val r = object : android.content.BroadcastReceiver() { override fun onReceive(c: android.content.Context?, i: Intent?) { permTick++; if (i?.getIntExtra(BluetoothAdapter.EXTRA_STATE, 0) == BluetoothAdapter.STATE_ON) link.restart() } }
            ctx.registerReceiver(r, android.content.IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED)); onDispose { ctx.unregisterReceiver(r) }
        }
        val btPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
            permTick++; link.restart()
            // Denied with no rationale = "don't ask again": Android shows no popup any more, so send them to the app's permission page.
            if (!ok && !shouldShowRequestPermissionRationale(Manifest.permission.BLUETOOTH_CONNECT)) startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }
        // Notification permission (Android 13+): asked once, when the first Claude Code session shows up. Same popup-then-settings fallback as Bluetooth.
        val notifPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
            if (!ok && !shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)) startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }
        val claudeSessions by link.claude.state.collectAsState()
        LaunchedEffect(claudeSessions.sessions.isNotEmpty()) { if (claudeSessions.sessions.isNotEmpty() && !link.claudeNotifier.allowed() && !store.notifAsked) { store.notifAsked = true; notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS) } }
        LaunchedEffect(state is LinkState.NotPaired) { // paired: ask once for alerts and keep the link alive in the background
            if (state is LinkState.NotPaired) return@LaunchedEffect
            if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
            runCatching { startForegroundService(Intent(ctx, LinkService::class.java)) }
        }
        val btEnable = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { permTick++; link.restart() }
        // Re-keyed on paired-ness so the prompt appears right after the first QR pairing, before any connect attempt.
        LaunchedEffect(state is LinkState.NotPaired) { if (state !is LinkState.NotPaired && Build.VERSION.SDK_INT >= 31 && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != android.content.pm.PackageManager.PERMISSION_GRANTED) btPerm.launch(Manifest.permission.BLUETOOTH_CONNECT) }
        BackHandler(page != Page.Main) { page = Page.Main }

        // Brief "connected" check before the deck (once per connection).
        LaunchedEffect(state is LinkState.Connected) { if (state is LinkState.Connected) { flash = true; delay(900); flash = false } else flash = false }
        LaunchedEffect(state) { if (state !is LinkState.Connecting) justPaired = false }

        // Non-blocking update check: on start and every ~6h; failures are silent.
        var update by remember { mutableStateOf<UpdateInfo?>(null) }
        var dismissed by remember { mutableStateOf(false) }
        var dialog by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            while (true) {
                val u = withContext(Dispatchers.IO) { Updater.check(BuildConfig.GITHUB_REPO, BuildConfig.VERSION_NAME) }
                if (u != null) update = u
                delay(if (update == null) 5 * 60_000L else 6 * 3600_000L) // no result (offline/rate-limited/none newer): retry in 5 min
            }
        }
        var checking by remember { mutableStateOf(false) }
        var upToDate by remember { mutableStateOf(false) }
        val checkNow = { scope.launch { checking = true; upToDate = false
            val u = withContext(Dispatchers.IO) { Updater.check(BuildConfig.GITHUB_REPO, BuildConfig.VERSION_NAME) }
            checking = false; if (u != null) { update = u; dismissed = false; dialog = true } else upToDate = true }; Unit }
        val install = { u: UpdateInfo -> scope.launch { withContext(Dispatchers.IO) { runCatching { Updater.downloadAndInstall(ctx, u) } }; dismissed = true; dialog = false }; Unit } // dialog shows its working sweep until the system installer takes over
        val appSettings = { ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) }
        val pc = store.load()?.name ?: "PC"
        val gear = { page = Page.Settings }

        @Suppress("UNUSED_VARIABLE") val tick = permTick
        val deck by link.soundDeck.state.collectAsState()
        val media by link.media.state.collectAsState()
        val launchSt by link.launch.state.collectAsState()
        val match by link.match.state.collectAsState()
        val p = store.load()
        val granted = { perm: String -> checkSelfPermission(perm) == android.content.pm.PackageManager.PERMISSION_GRANTED }
        val btGranted = Build.VERSION.SDK_INT < 31 || granted(Manifest.permission.BLUETOOTH_CONNECT)
        val camGranted = granted(Manifest.permission.CAMERA)
        val btEnabled = getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled != false
        val via = (state as? LinkState.Connected)?.via ?: (state as? LinkState.Connecting)?.via ?: ""
        val btRequired = p != null && p.tcp == null && !via.contains("usb", true) && via != "wifi"
        val rows = if (p == null) emptyList() else buildChecklist(pc, btRequired, btEnabled, btGranted, state, if (state is LinkState.Connected) deck.status else null)
        val onFix = { f: Fix -> when (f) {
            Fix.TurnOnBluetooth -> btEnable.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
            Fix.GrantPermission -> if (askedBt) appSettings() else { askedBt = true; btPerm.launch(Manifest.permission.BLUETOOTH_CONNECT) } // second tap after a denial: system won't ask again
            Fix.Retry -> link.restart()
            Fix.PairAgain -> page = Page.Pair
        }; Unit }
        val garage = GarageState(store.load()?.name, (state as? LinkState.Connected)?.via, BuildConfig.VERSION_NAME, upToDate, checking, disabled)
        val garageActions = remember { GarageActions({ store.clear(); link.restart(); page = Page.Main }, { page = Page.Pair }, { page = Page.Guide }, { checkNow() },
            { id, on -> disabled = if (on) disabled - id else disabled + id; store.disabledPages = disabled }, credits = { page = Page.Credits }) }
        val deckActions = remember { DeckActions(link.soundDeck) }
        val mediaActions = remember { MediaActions(link.media) }
        val launchActions = remember { LaunchActions(link.launch::run, link.launch::dismissResult, link.launch::requestOffers, link.launch::add, link.launch::addLink, link.launch::remove, link.launch::move, link.launch::clearOp) }
        val host = PageHost(deck, deckActions, media, mediaActions, garage, garageActions, claudeSessions, launchSt, launchActions, match, remember { MatchActions(link.match) })
        var scanNow by remember { mutableStateOf(false) }
        val guide = @Composable { onScan: () -> Unit, onSkip: () -> Unit ->
            GuideScreen(btGranted, camGranted, { if (Build.VERSION.SDK_INT >= 31) btPerm.launch(Manifest.permission.BLUETOOTH_CONNECT) }, { camPerm.launch(Manifest.permission.CAMERA) }, onScan, onSkip)
        }

        Surface(Modifier.fillMaxSize(), color = Deck.bg) {
            Box(Modifier.fillMaxSize()) {
                var bannerAt = Alignment.BottomEnd // the update banner goes where this screen has a free corner (home: bottom right, the grass)
                when {
                    page == Page.Pair -> { bannerAt = Alignment.BottomEnd; PairFlow({ store.save(it); justPaired = true; page = Page.Main; link.restart() }, startScanning = true, onClose = { page = Page.Main }) }
                    page == Page.Guide -> { bannerAt = Alignment.BottomCenter; guide({ page = Page.Pair }, { page = Page.Main }) } // stepper + close on top, next bottom-right
                    page == Page.Settings -> GaragePage(garage, garageActions, active = true) // from the checklist, outside the pager
                    page == Page.Credits -> CreditsScreen { page = Page.Main }
                    state is LinkState.NotPaired && !onboarded -> { bannerAt = Alignment.BottomCenter; guide({ store.onboarded = true; onboarded = true; scanNow = true }, { store.onboarded = true; onboarded = true }) }
                    state is LinkState.NotPaired -> { bannerAt = Alignment.BottomEnd; PairFlow({ store.save(it); justPaired = true; link.restart() }, startScanning = scanNow) }
                    state is LinkState.Connecting && justPaired && rows.none { it.status == StageStatus.Bad } -> PairingWaitScreen(pc) { store.clear(); justPaired = false; link.restart() }
                    rows.any { it.status != StageStatus.Ok } -> { bannerAt = Alignment.TopCenter; ChecklistScreen(pc, rows, onFix, gear, (state as? LinkState.Failed)?.note) } // name left, gear right
                    else -> HomeScreen(host, enabledPages(HomePages, disabled))
                }
                // On every screen, not only the deck: an update must be reachable while disconnected too.
                update?.takeIf { !dismissed }?.let { u ->
                    UpdateBanner(u.version, { dialog = true }, { dismissed = true }, Modifier.align(bannerAt).statusBarsPadding().navigationBarsPadding().padding(12.dp, 8.dp)) // home: bottom-right, clear of the board chips and every page's focal stage
                    if (dialog) UpdateDialog(u.version, { install(u) }, { dialog = false })
                }
                if (flash && state is LinkState.Connected) ConnectedFlash() // overlay: the deck below is live, no input blocked
            }
        }
    }
}
