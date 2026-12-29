package pass.ui

import android.view.HapticFeedbackConstants
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import java.util.concurrent.Executors
import kotlinx.coroutines.delay
import pass.link.Pairing
import pass.link.PairingEnd

/** The camera over the whole screen, clear in the middle and dark around it. */
@Composable fun Scan(camera: Boolean, problem: String?, busy: Boolean, onAllow: () -> Unit, onScanned: (ByteArray) -> Unit, onType: () -> Unit) = Box(Modifier.fillMaxSize().background(Color(0xFF0B0B0B))) {
    if (camera) Camera(onScanned)
    val top = 142
    val line = if (busy) Colors.accent else Color.White
    Canvas(Modifier.fillMaxSize()) {
        val side = 272.dp.toPx(); val inset = 14.dp.toPx(); val left = (size.width - side) / 2; val y = top.dp.toPx()
        val hole = Rect(Offset(left + inset, y + inset), Size(side - 2 * inset, side - 2 * inset))
        drawPath(Path().apply { fillType = PathFillType.EvenOdd; addRect(Rect(Offset.Zero, size)); addRoundRect(RoundRect(hole, CornerRadius(30.dp.toPx()))) }, Color(0xA8080808))
        val u = side / 272
        val corners = Path().apply {
            moveTo(2f, 70f); lineTo(2f, 44f); quadCircle(2f, 44f, 44f, 2f, true); lineTo(70f, 2f)
            moveTo(202f, 2f); lineTo(228f, 2f); quadCircle(228f, 2f, 270f, 44f, false); lineTo(270f, 70f)
            moveTo(270f, 202f); lineTo(270f, 228f); quadCircle(270f, 228f, 228f, 270f, true); lineTo(202f, 270f)
            moveTo(70f, 270f); lineTo(44f, 270f); quadCircle(44f, 270f, 2f, 228f, false); lineTo(2f, 202f)
            transform(androidx.compose.ui.graphics.Matrix().apply { translate(left, y); scale(u, u) })
        }
        drawPath(corners, line, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round))
    }
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height((top + 272 + 30).dp))
        Text(if (camera) "Scan the code on your Mac" else "Pass needs the camera to scan", color = Color.White, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 32.dp))
        Text(problem ?: if (busy) "Pairing…" else if (camera) "Click Pass in the menu bar to show it" else "Or type the code instead", Modifier.padding(top = 6.dp).width(280.dp).semantics { liveRegion = LiveRegionMode.Polite },
            if (problem != null) Colors.bad else Color(0xC7FFFFFF), textAlign = TextAlign.Center)
        if (!camera) FilledTonalButton(onAllow, Modifier.padding(top = 18.dp).height(48.dp)) { Text("Allow camera") }
        Spacer(Modifier.weight(1f))
        FilledTonalButton(onType, Modifier.navigationBarsPadding().padding(bottom = 24.dp).height(48.dp), contentPadding = PaddingValues(start = 18.dp, end = 22.dp),
            colors = ButtonDefaults.filledTonalButtonColors(Color(0xCC1B1B1B), Color.White)) {
            Icon(Icons.Keyboard, null, Modifier.size(20.dp)); Spacer(Modifier.width(10.dp)); Text("Type the code")
        }
    }
}

/** A quarter of a circle between two points of a corner. */
private fun Path.quadCircle(x1: Float, y1: Float, x2: Float, y2: Float, alongY: Boolean) {
    val k = .5523f
    if (alongY) cubicTo(x1, y1 + (y2 - y1) * k, x2 - (x2 - x1) * k, y2, x2, y2) else cubicTo(x1 + (x2 - x1) * k, y1, x2, y2 - (y2 - y1) * k, x2, y2)
}

@androidx.annotation.OptIn(ExperimentalGetImage::class)
@Composable private fun Camera(onScanned: (ByteArray) -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val scanned by rememberUpdatedState(onScanned)
    val view = remember { PreviewView(context).apply { scaleType = PreviewView.ScaleType.FILL_CENTER; implementationMode = PreviewView.ImplementationMode.COMPATIBLE } }
    AndroidView({ view }, Modifier.fillMaxSize())
    DisposableEffect(owner) {
        val thread = Executors.newSingleThreadExecutor()
        val scanner = BarcodeScanning.getClient(BarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build())
        val future = ProcessCameraProvider.getInstance(context)
        var last = ""
        var gone = false
        future.addListener({
            if (gone) return@addListener
            val preview = Preview.Builder().build().also { it.surfaceProvider = view.surfaceProvider }
            val analysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
            analysis.setAnalyzer(thread) { frame ->
                val image = frame.image ?: return@setAnalyzer frame.close()
                scanner.process(InputImage.fromMediaImage(image, frame.imageInfo.rotationDegrees))
                    .addOnSuccessListener { codes ->
                        // The same code once, so that a failed try is not repeated thirty times a second.
                        val text = codes.firstNotNullOfOrNull { it.rawValue?.takeIf { value -> Pairing.secretOf(value) != null } }
                        if (text != null && text != last && !gone) { last = text; view.performHapticFeedback(HapticFeedbackConstants.CONFIRM); scanned(Pairing.secretOf(text)!!) }
                    }
                    .addOnCompleteListener { frame.close() }
            }
            try { future.get().run { unbindAll(); bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis) } }
            catch (e: Exception) { android.util.Log.w("Pass", "No camera: $e") }
        }, ContextCompat.getMainExecutor(context))
        onDispose { gone = true; if (future.isDone) try { future.get().unbindAll() } catch (e: Exception) { }; scanner.close(); thread.shutdown() }
    }
}

@Composable fun TypeCode(end: PairingEnd?, met: Boolean, onCode: (String) -> Unit, onAgain: () -> Unit, onBack: () -> Unit) {
    var code by remember { mutableStateOf("") }
    var waiting by remember { mutableStateOf(false) }
    var slow by remember { mutableStateOf(false) }
    val shake = remember { Animatable(0f) }
    val view = LocalView.current
    val wrong = end != null && end != PairingEnd.DONE
    LaunchedEffect(end) {
        waiting = false
        if (!wrong) return@LaunchedEffect
        view.performHapticFeedback(HapticFeedbackConstants.REJECT)
        for (x in listOf(-9f, 8f, -6f, 4f, -2f, 0f)) shake.animateTo(x, tween(55))
    }
    LaunchedEffect(waiting) { slow = false; if (waiting) { delay(8000); slow = true } }
    // The keyboard can be faster than the screen, so this counts before "wrong" is taken back.
    val again = remember(end) { mutableStateOf(false) }
    fun typed(text: String) {
        if (end == PairingEnd.TOO_MANY || waiting) return
        val digits = text.filter { it in '0'..'9' }
        if (wrong && !again.value) { again.value = true; onAgain(); code = digits.drop(code.length) } else code = digits
        code = code.take(Pairing.DIGITS)
        if (code.length == Pairing.DIGITS) { waiting = true; onCode(code) }
    }
    val message = when {
        end == PairingEnd.TOO_MANY -> "That was the third wrong code. Go back, and open the code on your Mac again."
        end == PairingEnd.USED_CODE -> "That code was used already. Type the new one on your Mac."
        wrong -> "That code doesn’t match. Your Mac shows a new one now."
        waiting && slow && !met -> "Your Mac hasn’t found this phone yet. It has to be on the phone’s hotspot, or on the same Wi-Fi."
        waiting -> "Checking…"
        else -> ""
    }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(end == PairingEnd.TOO_MANY) { if (end == PairingEnd.TOO_MANY) keyboard?.hide() else { focus.requestFocus(); keyboard?.show() } }
    Column(Modifier.fillMaxSize().background(Colors.back).systemBarsPadding().imePadding().verticalScroll(rememberScrollState())) {
        Box(Modifier.padding(horizontal = 8.dp, vertical = 2.dp)) { Button(Icons.Back, "Back to scanning", onClick = onBack) }
        Column(Modifier.padding(horizontal = 24.dp).padding(top = 4.dp)) {
            Text("Type the code", style = MaterialTheme.typography.headlineLarge)
            Text("It’s under the QR code on your Mac.", Modifier.padding(top = 6.dp), Colors.dim, style = MaterialTheme.typography.titleMedium)
            // One field for all four boxes. Pressing them brings the keyboard back.
            BasicTextField(TextFieldValue(code, TextRange(code.length)), { typed(it.text) },
                Modifier.padding(top = 32.dp).fillMaxWidth().focusRequester(focus).offset { IntOffset(shake.value.dp.roundToPx(), 0) }.semantics { contentDescription = "4 digit code" },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.None, autoCorrectEnabled = false), singleLine = true,
                decorationBox = {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        repeat(Pairing.DIGITS) { i ->
                            val here = !wrong && !waiting && i == code.length
                            Box(Modifier.weight(1f).height(76.dp).clip(RoundedCornerShape(20.dp)).background(if (wrong) Colors.badBack else Colors.high)
                                .border(2.dp, if (wrong) Colors.bad else if (here) Colors.accent else Color.Transparent, RoundedCornerShape(20.dp)), Alignment.Center) {
                                if (i < code.length) Text(code[i].toString(), style = MaterialTheme.typography.headlineLarge.copy(fontSize = MaterialTheme.typography.headlineLarge.fontSize * 1.13f))
                                else if (here) Caret()
                            }
                        }
                    }
                })
            Text(message, Modifier.padding(top = 14.dp).heightIn(min = 42.dp).semantics { liveRegion = LiveRegionMode.Polite }, if (wrong) Colors.bad else Colors.dim)
        }
    }
}

@Composable private fun Caret() {
    val alpha by rememberInfiniteTransition(label = "caret").animateFloat(1f, 0f, infiniteRepeatable(tween(520), RepeatMode.Reverse), label = "caret")
    Box(Modifier.size(2.dp, 32.dp).background(Colors.accent.copy(alpha = alpha)))
}
