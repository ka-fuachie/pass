package pass

import android.Manifest
import android.annotation.SuppressLint
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS
import android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS
import android.provider.Settings.EXTRA_APP_PACKAGE
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.concurrent.thread
import kotlinx.coroutines.delay
import pass.link.PairingEnd
import pass.ui.Home
import pass.ui.HomeActions
import pass.ui.PassTheme
import pass.ui.Scan
import pass.ui.SettingsScreen
import pass.ui.TypeCode

class MainActivity : ComponentActivity() {
    private var clip by mutableStateOf<Clip?>(null)
    private var camera by mutableStateOf(false)
    private var notifications by mutableStateOf(true)
    private var background by mutableStateOf(true)
    /** Shown once, right after pairing. */
    private var explain by mutableStateOf(false)

    private var folder by mutableStateOf("Downloads")

    private val askFolder = registerForActivityResult(OpenDocumentTree()) { tree -> if (tree != null) keep(tree) }
    private val askCamera = registerForActivityResult(RequestPermission()) { look() }
    private var askedAgain = false
    private val askNotifications: ActivityResultLauncher<String> = registerForActivityResult(RequestPermission()) { allowed ->
        look()
        ListenService.start(this)
        // Neither yes nor no: the question went away without an answer. Once more, because Android will not ask by itself.
        if (!allowed && !askedAgain && !shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)) { askedAgain = true; askForNotifications() }
        else explain = !background
    }
    private val board by lazy { getSystemService(ClipboardManager::class.java) }
    private val copied = ClipboardManager.OnPrimaryClipChangedListener { readClip() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.auto(0, 0), SystemBarStyle.auto(0, 0))
        setContent { PassTheme { Screens() } }
    }

    override fun onStart() {
        super.onStart()
        core.listen()
        if (core.settings.paired != null) ListenService.start(this) else core.openPairing()
        core.changed()
        look()
        board.addPrimaryClipChangedListener(copied)
    }

    override fun onStop() {
        board.removePrimaryClipChangedListener(copied)
        if (core.settings.paired == null) core.closePairing()
        core.changed()
        super.onStop()
    }

    override fun onResume() { super.onResume(); core.onScreen = true; look() }

    override fun onPause() { core.onScreen = false; core.changed(); super.onPause() }

    /** Android gives the clipboard to an app only once its window is in front. */
    override fun onWindowFocusChanged(focus: Boolean) { super.onWindowFocusChanged(focus); if (focus) readClip() }

    private fun readClip() {
        if (core.settings.paired == null || !hasWindowFocus()) return
        thread { val now = Clip.board(this, arrived = false); runOnUiThread { clip = now } }
    }

    private fun allowed(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun look() {
        camera = allowed(Manifest.permission.CAMERA)
        notifications = Build.VERSION.SDK_INT < 33 || allowed(Manifest.permission.POST_NOTIFICATIONS)
        folder = core.settings.folder?.let(TreePlace::name) ?: "Downloads"
        background = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
    }

    @SuppressLint("BatteryLife") // Without it, the phone stops answering while it is locked. It was tested.
    private fun allowBackground() = startActivity(Intent(ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))

    private fun askForNotifications() { askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS) }

    private fun allowNotifications() {
        if (Build.VERSION.SDK_INT >= 33 && !allowed(Manifest.permission.POST_NOTIFICATIONS) && (shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS) || !core.settings.askedNotifications)) {
            core.settings.askedNotifications = true
            askForNotifications()
        } else startActivity(Intent(ACTION_APP_NOTIFICATION_SETTINGS).putExtra(EXTRA_APP_PACKAGE, packageName))
    }

    private fun choose(another: Boolean) { if (another) askFolder.launch(core.settings.folder) else keep(null) }

    /** Files go there from now on. Null is Downloads. */
    private fun keep(tree: Uri?) {
        val both = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        if (tree != null && tree.authority != TreePlace.PHONE) { Toast.makeText(this, "Choose a folder on this phone", Toast.LENGTH_LONG).show(); return }
        // The access to the folder before stays, because what was saved there is still in the list.
        if (tree != null) contentResolver.takePersistableUriPermission(tree, both)
        core.settings.folder = tree
        look()
    }

    private fun use(entry: Entry): String? = when (entry.kind) {
        "text", "image" -> { core.copy(entry); "Copied" }
        else -> try { Opening.of(this, entry)?.let { startActivity(it); "Opened" } } catch (e: RuntimeException) { "No app can open this" }
    }

    private enum class Page { SCAN, CODE, HOME, SETTINGS }

    @Composable private fun Screens() {
        val state by core.state.collectAsStateWithLifecycle()
        val end by core.pairingEnd.collectAsStateWithLifecycle()
        var typing by rememberSaveable { mutableStateOf(false) }
        var settings by rememberSaveable { mutableStateOf(false) }
        var scanning by rememberSaveable { mutableStateOf(false) }
        val paired = state.mac != null
        val page = if (paired) if (settings) Page.SETTINGS else Page.HOME else if (typing) Page.CODE else Page.SCAN

        LaunchedEffect(paired) {
            if (paired) {
                typing = false; scanning = false
                core.closePairing(); readClip()
                if (!core.settings.introduced) {
                    // Once the screen has settled. A question in the middle of the change goes away by itself.
                    delay(1200)
                    core.settings.introduced = true
                    if (notifications) explain = !background else { core.settings.askedNotifications = true; askForNotifications() }
                }
            }
            else {
                settings = false
                if (!camera && !core.settings.askedCamera) { core.settings.askedCamera = true; askCamera.launch(Manifest.permission.CAMERA) }
                while (true) { if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) core.openPairing(); delay(30_000) }
            }
        }
        LaunchedEffect(end) { if (end != null) scanning = false }
        BackHandler(typing || settings) { if (typing && end == PairingEnd.TOO_MANY) core.closePairing(); typing = false; settings = false; core.openPairing() }

        // The clock and the battery have to stand out from what is behind them.
        val bars = if (isSystemInDarkTheme() || page == Page.SCAN) SystemBarStyle.dark(0) else SystemBarStyle.light(0, 0)
        DisposableEffect(page == Page.SCAN) { enableEdgeToEdge(bars, bars); onDispose { } }

        AnimatedContent(page, transitionSpec = {
            if (targetState > initialState) (slideInHorizontally { it / 6 } + fadeIn()) togetherWith fadeOut() else fadeIn() togetherWith (slideOutHorizontally { it / 6 } + fadeOut())
        }, label = "page") { shown ->
            when (shown) {
                Page.SCAN -> PassTheme(isLight = false) { Scan(camera, if (end == PairingEnd.WRONG_QR) "That code is not good any more. Scan the one on your Mac now." else null, scanning, {
                    if (shouldShowRequestPermissionRationale(Manifest.permission.CAMERA) || !core.settings.askedCamera) askCamera.launch(Manifest.permission.CAMERA)
                    else startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                }, { scanning = true; core.pairWithSecret(it) }) { core.sawPairingEnd(); typing = true } }
                Page.CODE -> TypeCode(end, state.met, core::pairWithCode, core::sawPairingEnd) {
                    // Three wrong ones closed it, so this starts over.
                    if (end == PairingEnd.TOO_MANY) core.closePairing() else core.sawPairingEnd()
                    core.openPairing(); typing = false
                }
                Page.HOME -> Home(state, clip, HomeActions({ settings = true }, { clip?.let { ListenService.start(this@MainActivity, it.uris); core.send(it) } }, { core.cancel(it) }, { core.retry(it) }, ::use))
                Page.SETTINGS -> SettingsScreen(state, core.settings, background, ::allowBackground, notifications, ::allowNotifications, folder, ::choose, { core.forget() }, { core.clearReceived() }) { settings = false }
            }
        }
        if (explain) AlertDialog({ explain = false }, { TextButton({ explain = false; allowBackground() }) { Text("Continue") } }, dismissButton = { TextButton({ explain = false }) { Text("Not now") } },
            title = { Text("Let Pass run in the background") }, text = { Text("Otherwise Android cuts the connection while the phone is locked, and nothing arrives until you unlock it. Android asks next.") })
    }
}
