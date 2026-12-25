package app.companion.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import app.companion.Pairing
import app.companion.proto.B64
import com.google.zxing.*
import com.google.zxing.common.HybridBinarizer
import java.util.concurrent.Executors

@Composable
fun BigButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(modifier.pressable(onTap = onClick).background(Deck.accent, RoundedCornerShape(28.dp)).padding(horizontal = 56.dp, vertical = 32.dp),
        contentAlignment = Alignment.Center) {
        BasicText(text, style = TextStyle(color = Deck.bg, fontSize = 28.sp, fontWeight = FontWeight.Bold))
    }
}

@Composable
fun PairScreen(onPaired: (Pairing) -> Unit) {
    var scanning by remember { mutableStateOf(false) }
    var dev by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    if (scanning) {
        QrScanner(onText = { t ->
            val p = Pairing.parse(t)
            if (p != null) { scanning = false; onPaired(p) } else error = "That QR is not a Companion pairing code."
        }, onCancel = { scanning = false })
        return
    }
    Column(Modifier.fillMaxSize().padding(32.dp), Arrangement.Center, Alignment.CenterHorizontally) {
        BigButton("Pair") { error = null; scanning = true }
        Spacer(Modifier.height(24.dp))
        Text("Open Companion on your PC and scan the code it shows.", color = Deck.dim)
        error?.let { Text(it, color = Deck.danger, modifier = Modifier.padding(top = 12.dp)) }
        TextButton({ dev = true }, Modifier.padding(top = 32.dp)) { Text("Developer connect", color = Deck.dim) }
    }
    if (dev) DevDialog({ dev = false }) { dev = false; onPaired(it) }
}

@Composable
private fun DevDialog(onDismiss: () -> Unit, onPaired: (Pairing) -> Unit) {
    var hp by remember { mutableStateOf("") }
    var secret by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("TCP dev transport") },
        text = { Column {
            OutlinedTextField(hp, { hp = it }, label = { Text("host:port (10.0.2.2:5555)") }, singleLine = true)
            OutlinedTextField(secret, { secret = it }, label = { Text("secret (base64url)") }, singleLine = true)
        } },
        confirmButton = { TextButton({
            runCatching { Pairing("dev", "", B64.dec(secret.trim()), hp.trim()) }.getOrNull()?.let(onPaired)
        }) { Text("Connect") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } })
}

@Composable
private fun QrScanner(onText: (String) -> Unit, onCancel: () -> Unit) {
    val ctx = LocalContext.current
    var granted by remember { mutableStateOf(ctx.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    LaunchedEffect(Unit) { if (!granted) launcher.launch(Manifest.permission.CAMERA) }
    Box(Modifier.fillMaxSize()) {
        if (granted) CameraPreview(onText) else Text("Camera permission is needed to scan the code.", Modifier.align(Alignment.Center), color = Deck.dim)
        TextButton(onCancel, Modifier.align(Alignment.TopStart).padding(16.dp)) { Text("Cancel") }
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
