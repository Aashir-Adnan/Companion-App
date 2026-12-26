package app.companion

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import app.companion.transport.BtErrors
import app.companion.proto.AuthFailed
import app.companion.proto.Module
import app.companion.proto.Ready
import app.companion.proto.Session
import app.companion.claude.ClaudeModule
import app.companion.claude.ClaudeNotifier
import app.companion.launch.LaunchModule
import app.companion.match.MatchAlerts
import app.companion.match.MatchModule
import app.companion.media.MediaModule
import app.companion.sounddeck.SoundDeckModule
import app.companion.transport.BluetoothTransport
import app.companion.transport.TcpTransport
import app.companion.transport.Transport
import app.companion.transport.UsbAccessoryTransport
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

sealed interface LinkState {
    data object NotPaired : LinkState
    data class Connecting(val via: String, val stage: Stage = Stage.Computer) : LinkState
    data class Connected(val via: String, val ready: Ready) : LinkState
    data class Failed(val reason: String, val detail: String? = null, val stage: Stage = Stage.Computer, val repair: Boolean = false) : LinkState
}

/** Keeps one authenticated session alive: USB when attached, else Bluetooth (dev: TCP first if the pairing has one). */
class ConnectionManager(private val ctx: Context, private val store: PairingStore) {
    val soundDeck = SoundDeckModule()
    val media = MediaModule()
    val claudeNotifier = ClaudeNotifier(ctx)
    val claude = ClaudeModule(onAlert = { claudeNotifier.show(it) })
    val launch = LaunchModule()
    private val alerts = MatchAlerts(ctx)
    val match = MatchModule(alerts::found, alerts::over)
    private val modules: Map<String, Module> = listOf<Module>(soundDeck, media, claude, launch, match).associateBy { it.name } // module registry
    private val _state = MutableStateFlow<LinkState>(if (store.load() == null) LinkState.NotPaired else LinkState.Connecting("..."))
    val state: StateFlow<LinkState> = _state
    private val usb = UsbAccessoryTransport(ctx)
    @Volatile private var session: Session? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val runner = RestartableJob(scope) { loop() }

    fun start() = runner.startIfIdle()

    /** Call after saving a new pairing (or clearing it). */
    fun restart() { runner.restart(); session?.close(); _state.value = if (store.load() == null) LinkState.NotPaired else LinkState.Connecting("...") }

    private fun btAllowed() = Build.VERSION.SDK_INT < 31 || ctx.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    internal fun candidates(p: Pairing): List<Transport> = buildList {
        p.tcp?.let { t -> t.substringBefore(':').let { h -> t.substringAfter(':', "").toIntOrNull()?.let { add(TcpTransport(h, it)) } } }
        if (usb.attached() != null) add(usb)
        if (p.bt.isNotBlank() && btAllowed()) add(BluetoothTransport(ctx, p.bt))
    }

    private fun noTransportDetail(p: Pairing) = when {
        p.bt.isBlank() -> "no Bluetooth address in pairing"
        !btAllowed() -> "no Bluetooth permission"
        else -> "no transport available"
    }

    private suspend fun loop() {
        var backoff = 1000L
        while (currentCoroutineContext().isActive) {
            val p = store.load()
            if (p == null) { _state.value = LinkState.NotPaired; delay(1000); continue }
            val ts = candidates(p)
            var last = if (ts.isEmpty()) "No USB, Bluetooth permission or address" else "Can't reach the PC"
            var detail: String? = if (ts.isEmpty()) noTransportDetail(p) else null
            var wasConnected = false
            var failStage = Stage.Computer; var repair = false
            for (t in ts) {
                if (_state.value !is LinkState.Failed) _state.value = LinkState.Connecting(t.name) // a silent retry must not flip the checklist to "in progress" and back (blink)
                var s: Session? = null
                var reached = Stage.Computer
                try {
                    val c = t.open()
                    reached = Stage.SecureLink; if (_state.value !is LinkState.Failed) _state.value = LinkState.Connecting(t.name, reached)
                    if (!currentCoroutineContext().isActive) { c.close(); throw CancellationException() }
                    val ss = Session(c, modules)
                    s = ss; session = ss
                    ss.run(p.secret) { _state.value = LinkState.Connected(t.name, it); wasConnected = true }
                } catch (e: CancellationException) { throw e }
                catch (e: AuthFailed) { last = "Pairing rejected. Pair again."; failStage = Stage.SecureLink; repair = true; detail = "${t.name}: auth failed"; Log.w("KonBT", detail, e) }
                catch (e: Exception) { failStage = reached; repair = false; detail = "${t.name}: ${BtErrors.describe(e)}"; Log.w("KonBT", "$detail ($e)") } // try next transport
                finally { if (session === s) session = null }
                if (wasConnected) break
            }
            currentCoroutineContext().ensureActive() // a restart() during a blocking connect must not overwrite its fresh state
            if (wasConnected) backoff = 1000L
            _state.value = LinkState.Failed(last, detail, failStage, repair)
            delay(backoff); backoff = (backoff * 2).coerceAtMost(8000)
        }
    }
}

/** Cancel-and-relaunch. Always launches on restart: a cancelled-but-still-unwinding job must not block the new one. */
class RestartableJob(private val scope: CoroutineScope, private val body: suspend () -> Unit) {
    private var job: Job? = null
    @Synchronized fun startIfIdle() { if (job?.isActive != true) job = scope.launch { body() } }
    @Synchronized fun restart() { job?.cancel(); job = scope.launch { body() } }
}
