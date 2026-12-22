package br.com.moonaudio.moonlightcontrol.ui

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.content.IntentSender
import android.os.Build
import android.content.ActivityNotFoundException
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import br.com.moonaudio.moonlightcontrol.BuildConfig
import br.com.moonaudio.moonlightcontrol.R
import br.com.moonaudio.moonlightcontrol.data.download
import br.com.moonaudio.moonlightcontrol.data.sha256
import br.com.moonaudio.moonlightcontrol.midi.AndroidBluetoothMidi
import br.com.moonaudio.moonlightcontrol.midi.AndroidMidiKeepAlive
import br.com.moonaudio.moonlightcontrol.midi.AndroidMidiSource
import br.com.moonaudio.moonlightcontrol.midi.BluetoothMidiUi
import br.com.moonaudio.moonlightcontrol.midi.bluetoothMidiDataStore
import br.com.moonaudio.moonlightcontrol.shared.BluetoothMidi
import br.com.moonaudio.moonlightcontrol.shared.MidiKeepAlive
import br.com.moonaudio.moonlightcontrol.midi.MidiBridge
import br.com.moonaudio.moonlightcontrol.shared.MidiSource
import br.com.moonaudio.moonlightcontrol.shared.AppBridge
import br.com.moonaudio.moonlightcontrol.shared.DownloadFileName
import br.com.moonaudio.moonlightcontrol.shared.ParseResult
import br.com.moonaudio.moonlightcontrol.shared.ServerAddress
import br.com.moonaudio.moonlightcontrol.shared.TrustedCertificates
import kotlinx.coroutines.launch

object ConsoleScreenTags {
    const val ERROR = "console.error"
    const val RETRY = "console.retry"
    const val CHANGE_SERVER = "console.changeServer"
    const val CERT_DIALOG = "console.certificate"
    const val CERT_TRUST = "console.certificate.trust"
    const val CERT_CANCEL = "console.certificate.cancel"
}

/** A certificate waiting for the user's decision. */
private data class CertificatePrompt(
    val origin: String,
    val fingerprint: String,
    val verdict: TrustedCertificates.Verdict,
    val previous: String?,
)

/**
 * A download waiting for the user to choose where to save it. [pinnedSha256]: the certificate the
 * console is using right now (HTTPS), the only one the download will accept.
 */
private data class PendingDownload(
    val url: String,
    val userAgent: String?,
    val fileName: String,
    val pinnedSha256: String?,
)

/**
 * The MoonLightControl web UI, loaded from the server itself (same origin — BRIEF §4), full screen
 * with the screen kept on (BRIEF §5).
 *
 * - [origin]: the server's origin (`ServerAddress.origin`): only this origin gets the app bridge
 *   (BRIEF §6) and can be trusted with a self-signed certificate. Null for pages without one (tests).
 * - [onLoaded] runs each time the page (main frame) finished loading without error.
 * - [onExit] returns to the start screen (system back at the first page, "Change server", logout).
 * - [trustedCertificates] / [onTrustCertificate]: accepted self-signed certificates, a small set
 *   per origin (TrustedCertificates).
 * - [httpsOrigin] / [onSwitchToHttps]: for a page opened over http, the https origin of the same host
 *   and port. When the server redirects there (it moved to HTTPS), the console does not follow with
 *   the http origin's bridge and trust: [onSwitchToHttps] asks for a console on the https origin.
 * - [bluetoothMidiFactory]: Bluetooth controllers for a MIDI source (feature "midiBluetooth"); null =
 *   Android's (when the device has Bluetooth LE and companion device setup). Returning null = none.
 * - [midiSourceFactory]: where MIDI controllers come from (BRIEF §6, feature "midi"); null = Android's
 *   MidiManager when the device has MIDI. A factory returning null means no MIDI (not announced).
 */
@Composable
fun ConsoleScreen(
    url: String,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
    origin: String? = null,
    onLoaded: () -> Unit = {},
    trustedCertificates: Map<String, List<String>> = emptyMap(),
    onTrustCertificate: (origin: String, fingerprint: String) -> Unit = { _, _ -> },
    httpsOrigin: String? = null,
    onSwitchToHttps: () -> Unit = {},
    midiSourceFactory: (() -> MidiSource?)? = null,
    bluetoothMidiFactory: ((MidiSource) -> BluetoothMidi?)? = null,
    /** Keeps MIDI alive behind another app (feature "midiBackground"); the lambda handles "Stop". */
    midiKeepAliveFactory: ((onStop: () -> Unit) -> MidiKeepAlive?)? = null,
) {
    val context = LocalContext.current
    val createMidiSource = midiSourceFactory ?: { AndroidMidiSource.create(context) }
    // MIDI of the current WebView's page; replaced with the WebView.
    var midiBridge by remember { mutableStateOf<MidiBridge?>(null) }
    var bluetoothMidi by remember { mutableStateOf<BluetoothMidi?>(null) }

    // The keep-alive's notification (Android 13+): asked once, the first time reading starts.
    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val createKeepAlive = midiKeepAliveFactory ?: { onStop ->
        AndroidMidiKeepAlive(context, onStop) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    // Adding a Bluetooth controller: the permission, "turn Bluetooth on" and Android's own picker.
    var permissionDone by remember { mutableStateOf<((Boolean) -> Unit)?>(null) }
    val askPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        permissionDone?.invoke(granted)
        permissionDone = null
    }
    var enableDone by remember { mutableStateOf<((Boolean) -> Unit)?>(null) }
    val askEnable = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        enableDone?.invoke(result.resultCode == Activity.RESULT_OK)
        enableDone = null
    }
    var pickDone by remember { mutableStateOf<((Boolean, Intent?) -> Unit)?>(null) }
    val askPick = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        pickDone?.invoke(result.resultCode == Activity.RESULT_OK, result.data)
        pickDone = null
    }
    val bluetoothUi = remember {
        object : BluetoothMidiUi {
            override fun requestConnectPermission(done: (Boolean) -> Unit) {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return done(true)
                permissionDone = done
                askPermission.launch(Manifest.permission.BLUETOOTH_CONNECT)
            }

            override fun requestEnable(done: (Boolean) -> Unit) {
                enableDone = done
                try {
                    askEnable.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
                } catch (e: Exception) { // ActivityNotFound / SecurityException
                    enableDone = null
                    done(false)
                }
            }

            override fun pick(sender: IntentSender, done: (Boolean, Intent?) -> Unit) {
                pickDone = done
                askPick.launch(IntentSenderRequest.Builder(sender).build())
            }
        }
    }
    val createBluetoothMidi = bluetoothMidiFactory ?: { source ->
        (source as? AndroidMidiSource)?.let {
            AndroidBluetoothMidi.create(context, it, context.applicationContext.bluetoothMidiDataStore)
                ?.also { bt -> bt.ui = bluetoothUi }
        }
    }
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    var webView by remember { mutableStateOf<WebView?>(null) }
    // Bumped when the WebView's renderer dies, to build a fresh WebView instead of crashing the app.
    var generation by remember { mutableIntStateOf(0) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var certificatePrompt by remember { mutableStateOf<CertificatePrompt?>(null) }
    // Accepted in this session, before the persisted store catches up (avoids asking twice).
    val sessionTrust = remember { mutableStateListOf<Pair<String, String>>() }
    val currentOnLoaded by rememberUpdatedState(onLoaded)
    val currentOnExit by rememberUpdatedState(onExit)
    val currentOnSwitchToHttps by rememberUpdatedState(onSwitchToHttps)
    val currentTrusted by rememberUpdatedState(
        sessionTrust.fold(trustedCertificates) { acc, (o, fp) -> TrustedCertificates.trust(acc, o, fp) },
    )

    FullScreen()

    // In the background the reading stops (the page is told "no controllers", so the server releases
    // what was held) and comes back with the app.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> midiBridge?.onBackground()
                Lifecycle.Event.ON_START -> midiBridge?.onForeground()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Show import: <input type="file"> → the system file picker.
    var fileCallback by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }
    val openDocument = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        fileCallback?.onReceiveValue(uri?.let { arrayOf(it) })
        fileCallback = null
    }

    // Show export: the server's attachment → "save as" with the name the server gave.
    var pendingDownload by remember { mutableStateOf<PendingDownload?>(null) }
    val createDocument = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { target ->
        val job = pendingDownload
        pendingDownload = null
        if (job == null || target == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = runCatching {
                context.contentResolver.openOutputStream(target)!!.use { out ->
                    download(
                        url = job.url,
                        cookie = CookieManager.getInstance().getCookie(job.url),
                        userAgent = job.userAgent,
                        pinnedSha256 = job.pinnedSha256,
                        output = out,
                    )
                }
            }.onFailure { Log.w(TAG, "download failed", it) }.isSuccess
            val message = if (ok) R.string.download_saved else R.string.download_failed
            Toast.makeText(context, resources.getString(message, job.fileName), Toast.LENGTH_LONG).show()
        }
    }

    // System back: web history first (hash routes create entries), then leave the console.
    BackHandler {
        val view = webView
        if (loadError == null && view != null && view.canGoBack()) view.goBack() else currentOnExit()
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            // System bars are hidden and appear over the page on a swipe; only the camera cutout
            // is kept clear, so the page never resizes (and never re-lays out) mid-show.
            .windowInsetsPadding(WindowInsets.displayCutout),
    ) {
        key(generation) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    WebView(ctx).apply {
                        // MATCH_PARENT is essential: with AndroidView's default WRAP_CONTENT the
                        // WebView sizes its viewport to the content and CSS `100vh` becomes 0,
                        // which collapses the faders, scenes and fixtures views.
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                        keepScreenOn = true // no sleeping tablet mid-show
                        // MIDI may keep working behind another app: keep the page's renderer as
                        // important as when it is visible, so Android does not sacrifice it first.
                        setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
                        configure()
                        webViewClient = ConsoleWebViewClient(
                            expectedOrigin = origin,
                            httpsOrigin = httpsOrigin,
                            onSwitchToHttps = { currentOnSwitchToHttps() },
                            trusted = { currentTrusted },
                            onRendererGone = {
                                midiBridge?.pageGone()
                                generation++
                            },
                            onNewPage = { midiBridge?.pageGone() },
                            onMainFrameLoaded = { currentOnLoaded() },
                            onMainFrameError = { description -> loadError = description },
                            onCertificate = { prompt -> certificatePrompt = prompt },
                        )
                        webChromeClient = object : WebChromeClient() {
                            override fun onShowFileChooser(
                                view: WebView,
                                callback: ValueCallback<Array<Uri>>,
                                params: FileChooserParams,
                            ): Boolean {
                                fileCallback?.onReceiveValue(null)
                                fileCallback = callback
                                try {
                                    // .mlcshow has no registered MIME type: allow any file.
                                    openDocument.launch(arrayOf("*/*"))
                                } catch (e: ActivityNotFoundException) {
                                    fileCallback = null
                                    callback.onReceiveValue(null)
                                }
                                return true
                            }
                        }
                        setDownloadListener { downloadUrl, userAgent, contentDisposition, _, _ ->
                            val name = DownloadFileName.from(contentDisposition, downloadUrl, fallback = "show.mlcshow")
                            // Over HTTPS the download trusts exactly the certificate this page uses
                            // now, and only if the user accepted it for this origin.
                            val current = certificate?.sha256()
                            val pin = current?.takeIf { fp ->
                                origin != null && fp in currentTrusted[origin].orEmpty()
                            }
                            pendingDownload = PendingDownload(downloadUrl, userAgent, name, pin)
                            createDocument.launch(name)
                        }
                        val midiSource = createMidiSource()
                        val bluetooth = midiSource?.let(createBluetoothMidi)
                        bluetoothMidi = bluetooth
                        var bridge: MidiBridge? = null
                        val keepAlive = midiSource?.let { createKeepAlive { bridge?.stopRequestedByUser() } }
                        val midi = midiSource?.let { MidiBridge(it, bluetooth, keepAlive) }
                        bridge = midi
                        midiBridge = midi
                        if (origin != null) {
                            installBridge(
                                origin,
                                features = AppBridge.features(
                                    midi = midi != null,
                                    midiBluetooth = bluetooth != null,
                                    midiBackground = keepAlive != null,
                                ),
                                onMidi = { message, reply -> midi?.onMessage(message, reply) },
                                onLeave = { logout ->
                                    midi?.pageGone()
                                    if (logout) CookieManager.getInstance().flush()
                                    currentOnExit()
                                },
                            )
                        }
                        loadUrl(url)
                        webView = this
                    }
                },
                onRelease = { view ->
                    if (webView === view) {
                        webView = null
                        midiBridge?.pageGone()
                        midiBridge = null
                        (bluetoothMidi as? AndroidBluetoothMidi)?.close()
                        bluetoothMidi = null
                    }
                    view.destroy()
                },
            )
        }

        loadError?.let { description ->
            ErrorView(
                address = url,
                description = description,
                onRetry = {
                    loadError = null
                    webView?.loadUrl(url)
                },
                onChangeServer = { currentOnExit() },
            )
        }
    }

    certificatePrompt?.let { prompt ->
        CertificateDialog(
            prompt = prompt,
            onTrust = {
                certificatePrompt = null
                sessionTrust += prompt.origin to prompt.fingerprint
                onTrustCertificate(prompt.origin, prompt.fingerprint)
                loadError = null
                webView?.loadUrl(url)
            },
            onCancel = { certificatePrompt = null },
        )
    }
}

/** Hides the system bars while the console is shown; a swipe shows them for a moment. */
@Composable
private fun FullScreen() {
    val activity = LocalActivity.current ?: return
    DisposableEffect(activity) {
        val controller = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
        onDispose { controller.show(WindowInsetsCompat.Type.systemBars()) }
    }
}

@Composable
private fun ErrorView(
    address: String,
    description: String,
    onRetry: () -> Unit,
    onChangeServer: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxSize().testTag(ConsoleScreenTags.ERROR),
        color = MaterialTheme.colorScheme.background,
    ) {
        Column(
            modifier = Modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        ) {
            Text(
                stringResource(R.string.console_error_title),
                style = MaterialTheme.typography.headlineSmall,
                textAlign = TextAlign.Center,
            )
            Text(
                stringResource(R.string.console_error_detail, address, description),
                modifier = Modifier.widthIn(max = 560.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                OutlinedButton(onClick = onChangeServer, modifier = Modifier.testTag(ConsoleScreenTags.CHANGE_SERVER)) {
                    Text(stringResource(R.string.console_change_server))
                }
                Button(onClick = onRetry, modifier = Modifier.testTag(ConsoleScreenTags.RETRY)) {
                    Text(stringResource(R.string.console_retry))
                }
            }
        }
    }
}

@Composable
private fun CertificateDialog(prompt: CertificatePrompt, onTrust: () -> Unit, onCancel: () -> Unit) {
    val changed = prompt.verdict == TrustedCertificates.Verdict.CHANGED
    val presented = TrustedCertificates.formatFingerprint(prompt.fingerprint)
    val server = (ServerAddress.parse(prompt.origin) as? ParseResult.Valid)?.address?.label ?: prompt.origin
    AlertDialog(
        modifier = Modifier.testTag(ConsoleScreenTags.CERT_DIALOG),
        onDismissRequest = onCancel,
        title = {
            Text(
                stringResource(if (changed) R.string.cert_changed_title else R.string.cert_unknown_title),
                color = if (changed) MaterialTheme.colorScheme.error else Color.Unspecified,
            )
        },
        text = {
            Text(
                if (changed) {
                    stringResource(
                        R.string.cert_changed_message,
                        server,
                        prompt.previous?.let { TrustedCertificates.formatFingerprint(it) }.orEmpty(),
                        presented,
                    )
                } else {
                    stringResource(R.string.cert_unknown_message, server, presented)
                },
            )
        },
        // First use is normal: "trust" is the prominent choice. A changed certificate is not: there
        // the safe choice (cancel) is the prominent one.
        confirmButton = {
            if (changed) {
                TextButton(onClick = onTrust, modifier = Modifier.testTag(ConsoleScreenTags.CERT_TRUST)) {
                    Text(stringResource(R.string.cert_trust_new), color = MaterialTheme.colorScheme.error)
                }
            } else {
                Button(onClick = onTrust, modifier = Modifier.testTag(ConsoleScreenTags.CERT_TRUST)) {
                    Text(stringResource(R.string.cert_trust))
                }
            }
        },
        dismissButton = {
            if (changed) {
                Button(onClick = onCancel, modifier = Modifier.testTag(ConsoleScreenTags.CERT_CANCEL)) {
                    Text(stringResource(R.string.cert_cancel))
                }
            } else {
                TextButton(onClick = onCancel, modifier = Modifier.testTag(ConsoleScreenTags.CERT_CANCEL)) {
                    Text(stringResource(R.string.cert_cancel))
                }
            }
        },
    )
}

/** Injects `window.MoonLightApp` into [origin]'s pages only (BRIEF §6). */
private fun WebView.installBridge(
    origin: String,
    features: List<String>,
    onMidi: (AppBridge.Incoming, JavaScriptReplyProxy) -> Unit,
    onLeave: (logout: Boolean) -> Unit,
) {
    if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) return // plain browser shell
    try {
        WebViewCompat.addWebMessageListener(this, AppBridge.OBJECT_NAME, setOf(origin)) { _, message, _, isMainFrame, reply ->
            if (!isMainFrame) return@addWebMessageListener
            when (val incoming = AppBridge.parse(message.data)) {
                is AppBridge.Incoming.Ready -> reply.postMessage(AppBridge.hello(BuildConfig.VERSION_NAME, features))
                AppBridge.Incoming.Logout -> onLeave(true)
                AppBridge.Incoming.SwitchHost -> onLeave(false)
                AppBridge.Incoming.MidiStart, AppBridge.Incoming.MidiStop,
                AppBridge.Incoming.MidiBluetoothList, AppBridge.Incoming.MidiBluetoothAdd,
                is AppBridge.Incoming.MidiBluetoothForget,
                -> onMidi(incoming, reply)
                null -> Unit
            }
        }
    } catch (e: IllegalArgumentException) {
        Log.w(TAG, "app bridge not installed for $origin", e) // malformed origin rule
    }
}

/**
 * Keeps navigation inside the WebView, reports successful loads and main-frame errors, handles
 * self-signed certificates (trust on first use, never blindly) and survives renderer crashes: the
 * dead WebView must not be used again, so [onRendererGone] asks for a new one.
 */
private class ConsoleWebViewClient(
    private val expectedOrigin: String?,
    private val httpsOrigin: String?,
    private val onSwitchToHttps: () -> Unit,
    private val trusted: () -> Map<String, List<String>>,
    private val onRendererGone: () -> Unit,
    /** A new document starts loading in the main frame (load, reload): the old page is gone. */
    private val onNewPage: () -> Unit,
    private val onMainFrameLoaded: () -> Unit,
    private val onMainFrameError: (String) -> Unit,
    private val onCertificate: (CertificatePrompt) -> Unit,
) : WebViewClient() {
    private var mainFrameFailed = false
    private var switched = false

    /**
     * True when [url] is the https origin of the http page this console opened: the server moved to
     * HTTPS. The console then asks for a new console on that origin (bridge and trust go with the
     * origin) instead of following the redirect here.
     */
    private fun switchesToHttps(view: WebView, url: String?): Boolean {
        if (httpsOrigin == null || originOf(url) != httpsOrigin) return false
        if (!switched) {
            switched = true
            mainFrameFailed = true // this page is being replaced, not loaded
            view.stopLoading()
            onSwitchToHttps()
        }
        return true
    }

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
        request.isForMainFrame && switchesToHttps(view, request.url.toString())

    override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
        onNewPage()
        if (switchesToHttps(view, url)) return
        mainFrameFailed = false
    }

    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
        if (!request.isForMainFrame || switched) return // a page being replaced is not an error
        mainFrameFailed = true
        onMainFrameError(error.description?.toString().orEmpty().ifEmpty { "error ${error.errorCode}" })
    }

    override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, errorResponse: WebResourceResponse) {
        if (!request.isForMainFrame || switched) return
        mainFrameFailed = true
        onMainFrameError("HTTP ${errorResponse.statusCode} ${errorResponse.reasonPhrase.orEmpty()}".trim())
    }

    @SuppressLint("WebViewClientOnReceivedSslError") // Proceeds only for the certificate the user accepted.
    override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
        val origin = originOf(error.url)
        if (httpsOrigin != null && origin == httpsOrigin) {
            // Redirected from http to the same server's https: switch, don't judge it here.
            handler.cancel()
            switchesToHttps(view, error.url)
            return
        }
        val fingerprint = error.certificate?.sha256()
        if (expectedOrigin == null || origin != expectedOrigin || fingerprint == null) {
            // Only the chosen server's own certificate can ever be trusted.
            handler.cancel()
            mainFrameFailed = true
            onMainFrameError(view.context.getString(R.string.console_error_certificate))
            return
        }
        val known = trusted()
        when (val verdict = TrustedCertificates.verdict(known, origin, fingerprint)) {
            TrustedCertificates.Verdict.TRUSTED -> handler.proceed()
            else -> {
                handler.cancel()
                mainFrameFailed = true
                onMainFrameError(view.context.getString(R.string.console_error_certificate))
                onCertificate(CertificatePrompt(origin, fingerprint, verdict, known[origin]?.firstOrNull()))
            }
        }
    }

    override fun onPageFinished(view: WebView, url: String?) {
        if (!mainFrameFailed) onMainFrameLoaded()
    }

    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
        Log.w(TAG, "WebView renderer gone (crashed: ${detail.didCrash()}); recreating the console")
        onRendererGone()
        return true
    }
}

/** `https://10.1.1.20:23232/x` → `https://10.1.1.20:23232` (default ports omitted, like a browser). */
internal fun originOf(url: String?): String? {
    val uri = url?.let { runCatching { it.toUri() }.getOrNull() } ?: return null
    val scheme = uri.scheme?.lowercase() ?: return null
    val host = uri.host?.lowercase() ?: return null
    val hostPart = if (':' in host && !host.startsWith("[")) "[$host]" else host
    val port = uri.port
    val defaultPort = when (scheme) { "http" -> 80; "https" -> 443; else -> -1 }
    return if (port == -1 || port == defaultPort) "$scheme://$hostPart" else "$scheme://$hostPart:$port"
}

private const val TAG = "ConsoleScreen"

@SuppressLint("SetJavaScriptEnabled") // The web UI is a JavaScript app; only the chosen server is loaded.
private fun WebView.configure() {
    settings.apply {
        javaScriptEnabled = true
        domStorageEnabled = true // the UI keeps device preferences in localStorage
        textZoom = 100 // system font scaling must not break the fader layout
        builtInZoomControls = false
        displayZoomControls = false
        setSupportZoom(false)
        userAgentString = "$userAgentString MoonLightControlAndroid/${BuildConfig.VERSION_NAME}"
    }
    if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
        // The UI has its own dark theme; don't let WebView invert it again.
        WebSettingsCompat.setAlgorithmicDarkeningAllowed(settings, false)
    }
    overScrollMode = View.OVER_SCROLL_NEVER
    setBackgroundColor(android.graphics.Color.BLACK)
    CookieManager.getInstance().setAcceptCookie(true)
}
