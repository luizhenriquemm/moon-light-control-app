package br.com.moonaudio.moonlightcontrol.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import br.com.moonaudio.moonlightcontrol.LocalNetworkAccess
import br.com.moonaudio.moonlightcontrol.data.ProbeTimeouts
import br.com.moonaudio.moonlightcontrol.data.RecentServersStore
import br.com.moonaudio.moonlightcontrol.data.ServerDiscovery
import br.com.moonaudio.moonlightcontrol.data.TrustedCertificatesStore
import br.com.moonaudio.moonlightcontrol.data.healthGet
import br.com.moonaudio.moonlightcontrol.data.recentServersDataStore
import br.com.moonaudio.moonlightcontrol.data.trustedCertificatesDataStore
import br.com.moonaudio.moonlightcontrol.shared.ServerAddress
import br.com.moonaudio.moonlightcontrol.shared.ServerProbe
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Saves a nullable [ServerAddress] across configuration changes and process recreation. */
private val AddressSaver = Saver<ServerAddress?, List<Any>>(
    save = { address -> address?.let { listOf(it.https, it.host, it.port) } ?: emptyList() },
    restore = { parts ->
        if (parts.size == 3) ServerAddress.fromParts(parts[0] as Boolean, parts[1] as String, parts[2] as Int) else null
    },
)

/**
 * Navigation between the start screen (recent servers, servers found on the network, typed
 * address) and the console. Named hosts / editing / auto-resume come later in milestone 2.
 */
@Composable
fun MoonLightApp() {
    val context = LocalContext.current
    val store = remember { RecentServersStore(context.applicationContext.recentServersDataStore) }
    val discovery = remember { ServerDiscovery.create(context) }
    val recentServers by store.servers.collectAsStateWithLifecycle(initialValue = emptyList())
    val certificates = remember { TrustedCertificatesStore(context.applicationContext.trustedCertificatesDataStore) }
    val trustedCertificates by certificates.certificates.collectAsStateWithLifecycle(initialValue = emptyMap())
    val scope = rememberCoroutineScope()

    // The opened server; null = start screen. Survives process recreation.
    var consoleAddress by rememberSaveable(stateSaver = AddressSaver) { mutableStateOf(null) }
    // What to do once the local network permission is granted: open a server, or scan.
    var pendingRequest by remember { mutableStateOf<OpenRequest?>(null) }
    var pendingScan by rememberSaveable { mutableStateOf(false) }
    var localNetworkDenied by rememberSaveable { mutableStateOf(false) }

    // Discovery results live as long as the app does (also while a server is open).
    var discoveryUi by remember { mutableStateOf(DiscoveryUi()) }
    var scanJob by remember { mutableStateOf<Job?>(null) }
    // Checking how a server answers (http or https) before opening it.
    var connecting by remember { mutableStateOf<ServerAddress?>(null) }
    var connectJob by remember { mutableStateOf<Job?>(null) }

    fun startScan() {
        val ranges = discovery.ranges()
        if (ranges.isEmpty()) {
            discoveryUi = DiscoveryUi(status = DiscoveryUi.Status.NO_NETWORK)
            return
        }
        scanJob?.cancel()
        discoveryUi = DiscoveryUi(status = DiscoveryUi.Status.SCANNING, ranges = ranges)
        scanJob = scope.launch {
            val found = discovery.scan(
                onFound = { server -> discoveryUi = discoveryUi.copy(found = discoveryUi.found + server) },
            )
            discoveryUi = discoveryUi.copy(status = DiscoveryUi.Status.DONE, found = found)
        }
    }

    fun showConsole(target: ServerAddress) {
        connecting = null
        consoleAddress = target
    }

    /**
     * Opens [request]: https and found servers directly; http (typed or saved) after asking the
     * server how it answers now (ServerProbe). A saved http server that moved to https is replaced
     * in the recent list by its https address.
     */
    fun open(request: OpenRequest) {
        scanJob?.cancel() // leave the network to the console
        if (discoveryUi.status == DiscoveryUi.Status.SCANNING) {
            discoveryUi = discoveryUi.copy(status = DiscoveryUi.Status.IDLE)
        }
        connectJob?.cancel()
        val address = request.address
        if (address.https || request.source == OpenRequest.Source.FOUND) {
            showConsole(address)
            return
        }
        connecting = address
        connectJob = scope.launch {
            val resolved = ServerProbe.resolveForOpening(
                address,
                assumeHttpsIfSilent = request.source == OpenRequest.Source.TYPED,
            ) { healthGet(it, network = null, timeouts = ProbeTimeouts.OPEN) }
            if (request.source == OpenRequest.Source.RECENT && resolved != address) {
                store.replace(address, resolved)
            }
            showConsole(resolved)
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        localNetworkDenied = !granted
        if (granted) {
            pendingRequest?.let(::open)
            if (pendingScan) startScan()
        }
        pendingRequest = null
        pendingScan = false
    }

    /** Runs [action] now if local network access is allowed, else asks first (Android 17+). */
    fun withLocalNetwork(onAsk: () -> Unit, action: () -> Unit) {
        val permission = LocalNetworkAccess.permission
        if (permission == null || LocalNetworkAccess.isGranted(context)) {
            localNetworkDenied = false
            action()
        } else {
            onAsk()
            permissionLauncher.launch(permission)
        }
    }

    val address = consoleAddress
    if (address != null) {
        // A new console (WebView, bridge, trust) for every origin.
        key(address) {
            val httpsVersion = if (address.https) null else address.copy(https = true)
            ConsoleScreen(
                url = address.rootUrl,
                origin = address.origin,
                onExit = { consoleAddress = null },
                // A server goes to the recent list once its page actually loaded.
                onLoaded = { scope.launch { store.recordSuccess(address) } },
                trustedCertificates = trustedCertificates,
                onTrustCertificate = { origin, fingerprint -> scope.launch { certificates.trust(origin, fingerprint) } },
                httpsOrigin = httpsVersion?.origin,
                onSwitchToHttps = {
                    if (httpsVersion != null) {
                        scope.launch { store.replace(address, httpsVersion) }
                        consoleAddress = httpsVersion
                    }
                },
            )
        }
    } else {
        ConnectScreen(
            recentServers = recentServers,
            onRemoveRecent = { scope.launch { store.remove(it) } },
            discovery = discoveryUi,
            onFindServers = { withLocalNetwork(onAsk = { pendingScan = true }) { startScan() } },
            localNetworkDenied = localNetworkDenied,
            connecting = connecting,
            onOpen = { request -> withLocalNetwork(onAsk = { pendingRequest = request }) { open(request) } },
            onOpenAppSettings = {
                context.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                        .setData(Uri.fromParts("package", context.packageName, null)),
                )
            },
        )
    }
}
