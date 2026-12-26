package app.companion.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import app.companion.Pairing
import app.companion.R
import app.companion.proto.B64
import app.companion.ui.theme.Tokens
import com.google.zxing.*
import com.google.zxing.common.HybridBinarizer
import kotlinx.coroutines.delay
import java.util.concurrent.Executors

/** Not-paired home -> scanner. [onClose] set = opened from Settings (back leaves, instead of returning to the home). */
@Composable
fun PairFlow(onPaired: (Pairing) -> Unit, startScanning: Boolean = false, onClose: (() -> Unit)? = null) {
    var scanning by remember { mutableStateOf(startScanning) }
    var dev by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val badCode = stringResource(R.string.not_kon_code)
    if (scanning) {
        ScanScreen(onFound = { onPaired(it) }, onBadCode = { error = badCode }, onCancel = { error = null; if (onClose != null) onClose() else scanning = false })
    } else {
        NotPairedScreen(onScan = { error = null; scanning = true }, onDev = { dev = true }, error = error)
        if (dev) DevDialog({ dev = false }) { dev = false; onPaired(it) }
    }
}

@Composable
fun DevDialog(onDismiss: () -> Unit, onPaired: (Pairing) -> Unit) {
    var hp by remember { mutableStateOf("") }
    var secret by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(stringResource(R.string.dev_title)) },
        text = { Column {
            OutlinedTextField(hp, { hp = it }, label = { Text(stringResource(R.string.dev_host)) }, singleLine = true)
            OutlinedTextField(secret, { secret = it }, label = { Text(stringResource(R.string.dev_secret)) }, singleLine = true)
        } },
        confirmButton = { TextButton({
            runCatching { Pairing("dev", "", B64.dec(secret.trim()), hp.trim()) }.getOrNull()?.let(onPaired)
        }) { Text(stringResource(R.string.dev_connect)) } },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } })
}

@Composable
private fun ScanScreen(onFound: (Pairing) -> Unit, onBadCode: () -> Unit, onCancel: () -> Unit) {
    val ctx = LocalContext.current
    var granted by remember { mutableStateOf(ctx.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    var asked by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it; asked = true }
    LaunchedEffect(Unit) { if (!granted) launcher.launch(Manifest.permission.CAMERA) }
    if (!granted) {
        CameraPermScreen(onAllow = { launcher.launch(Manifest.permission.CAMERA) },
            onAppSettings = { ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + ctx.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) })
        return
    }
    var found by remember { mutableStateOf<Pairing?>(null) }
    var bad by remember { mutableStateOf(false) }
    LaunchedEffect(found) { found?.let { delay(700); onFound(it) } }
    LaunchedEffect(bad) { if (bad) { delay(1200); bad = false } }
    Box(Modifier.fillMaxSize()) {
        CameraPreview { t ->
            if (found == null) { val p = Pairing.parse(t); if (p != null) found = p else { bad = true; onBadCode() } }
        }
        Viewfinder(ok = found != null, bad = bad)
        IconBtn(R.drawable.ic_close, stringResource(R.string.close), onCancel, Modifier.align(Alignment.TopStart).statusBarsPadding().padding(8.dp), ghost = true, size = 48.dp, tint = Color.White)
        Tabula(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 16.dp)) { Engraved(stringResource(R.string.scan_hint), size = 13.sp) }
    }
}

/** Scrim with a rounded cut-out, corner brackets (accent -> green when found, red on a wrong code) and a scan line (translationY). */
private val Finder = 200.dp // landscape: leaves room for the hint below

@Composable
private fun Viewfinder(ok: Boolean, bad: Boolean) {
    val reduced = rememberReducedMotion()
    val snap = remember { androidx.compose.animation.core.Animatable(1f) }
    LaunchedEffect(ok) { if (ok && !reduced) { snap.snapTo(1.12f); snap.animateTo(1f, androidx.compose.animation.core.tween(Tokens.Motion.DurMed, easing = Tokens.Motion.easeOut)) } }
    val line = infinite(1800, easing = Tokens.Motion.easeInOut, reverse = true)
    val color = if (ok) Deck.ok else if (bad) Deck.danger else Deck.hi
    Box(Modifier.fillMaxSize(), Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val side = Finder.toPx(); val tl = Offset((size.width - side) / 2, (size.height - side) / 2 - 20.dp.toPx())
            val r = 20.dp.toPx()
            val hole = Path().apply { addRoundRect(RoundRect(tl.x, tl.y, tl.x + side, tl.y + side, CornerRadius(r))) }
            val scrim = Path().apply { fillType = PathFillType.EvenOdd; addRect(androidx.compose.ui.geometry.Rect(0f, 0f, size.width, size.height)); addPath(hole) }
            drawPath(scrim, Color(0xAA000000))
        }
        Box(Modifier.size(Finder).offset(y = (-20).dp).graphicsLayer { scaleX = snap.value; scaleY = snap.value }) {
            Canvas(Modifier.fillMaxSize()) {
                val s = size.width; val r = 20.dp.toPx(); val L = 56.dp.toPx(); val w = 5.dp.toPx()
                val p = Path().apply {
                    moveTo(0f, L); lineTo(0f, r); arcTo(androidx.compose.ui.geometry.Rect(0f, 0f, 2 * r, 2 * r), 180f, 90f, false); lineTo(L, 0f)
                    moveTo(s - L, 0f); lineTo(s - r, 0f); arcTo(androidx.compose.ui.geometry.Rect(s - 2 * r, 0f, s, 2 * r), 270f, 90f, false); lineTo(s, L)
                    moveTo(s, s - L); lineTo(s, s - r); arcTo(androidx.compose.ui.geometry.Rect(s - 2 * r, s - 2 * r, s, s), 0f, 90f, false); lineTo(s - L, s)
                    moveTo(L, s); lineTo(r, s); arcTo(androidx.compose.ui.geometry.Rect(0f, s - 2 * r, 2 * r, s), 90f, 90f, false); lineTo(0f, s - L)
                }
                drawPath(p, color, style = Stroke(w, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            if (ok) Box(Modifier.align(Alignment.Center).size(56.dp).background(Deck.ok, androidx.compose.foundation.shape.CircleShape), Alignment.Center) { DrawnCheck(size = 32.dp) }
            else Box(Modifier.padding(horizontal = 12.dp).fillMaxWidth().height(2.dp).graphicsLayer { translationY = line.value * (Finder - 4.dp).toPx() }.background(color, androidx.compose.foundation.shape.CircleShape))
        }
    }
}

@Composable
private fun CameraPreview(onText: (String) -> Unit) {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val exec = remember { Executors.newSingleThreadExecutor() }
    val cb = rememberUpdatedState(onText)
    DisposableEffect(Unit) { onDispose { exec.shutdown() } }
    AndroidView(modifier = Modifier.fillMaxSize(), factory = { c ->
        val pv = PreviewView(c)
        val fut = ProcessCameraProvider.getInstance(c)
        fut.addListener({
            val prov = fut.get()
            val preview = Preview.Builder().build().also { it.surfaceProvider = pv.surfaceProvider }
            val reader = MultiFormatReader().apply { setHints(mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE))) }
            val analysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
            analysis.setAnalyzer(exec) { img ->
                try {
                    val plane = img.planes[0]; val buf = plane.buffer
                    val data = ByteArray(buf.remaining()).also { buf.get(it) }
                    // Y plane only (luminance); rowStride may exceed width.
                    val src = PlanarYUVLuminanceSource(data, plane.rowStride, img.height, 0, 0, img.width, img.height, false)
                    val text = reader.decodeWithState(BinaryBitmap(HybridBinarizer(src))).text
                    ContextCompat.getMainExecutor(ctx).execute { cb.value(text) }
                } catch (_: NotFoundException) {} catch (_: Exception) {} finally { reader.reset(); img.close() }
            }
            prov.unbindAll()
            prov.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
        }, ContextCompat.getMainExecutor(c))
        pv
    })
}
