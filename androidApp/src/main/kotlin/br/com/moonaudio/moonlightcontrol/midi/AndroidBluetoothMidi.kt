package br.com.moonaudio.moonlightcontrol.midi

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.companion.AssociationInfo
import android.companion.AssociationRequest
import android.companion.BluetoothLeDeviceFilter
import android.companion.CompanionDeviceManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.IntentSender
import android.content.pm.PackageManager
import android.media.midi.MidiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.datastore.core.DataStore
import br.com.moonaudio.moonlightcontrol.shared.BluetoothMidi
import br.com.moonaudio.moonlightcontrol.shared.BluetoothMidiConnection
import br.com.moonaudio.moonlightcontrol.shared.BluetoothMidiDeviceStatus
import br.com.moonaudio.moonlightcontrol.shared.BluetoothMidiMemory
import br.com.moonaudio.moonlightcontrol.shared.BluetoothMidiReconnector
import br.com.moonaudio.moonlightcontrol.shared.BluetoothMidiState
import br.com.moonaudio.moonlightcontrol.shared.BluetoothMidiStatus
import br.com.moonaudio.moonlightcontrol.shared.Cancellable
import br.com.moonaudio.moonlightcontrol.shared.Scheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** What the add flow needs from the screen: permission, "turn Bluetooth on", Android's picker. */
interface BluetoothMidiUi {
    fun requestConnectPermission(done: (granted: Boolean) -> Unit)
    fun requestEnable(done: (enabled: Boolean) -> Unit)
    fun pick(sender: IntentSender, done: (resultOk: Boolean, data: Intent?) -> Unit)
}

/**
 * Bluetooth LE MIDI controllers (BRIEF §6, feature "midiBluetooth"). Android offers a BLE MIDI
 * controller to MidiManager only after an app opens it with `openBluetoothDevice`; this class finds a
 * controller once (CompanionDeviceManager: Android's own list, no scan or location permission),
 * remembers it, and while the page reads MIDI opens it again and again ([BluetoothMidiReconnector]).
 * An opened controller is handed to [source] and read like any other (part A). Main thread only.
 */
@SuppressLint("MissingPermission") // Every Bluetooth call is guarded by hasConnectPermission().
class AndroidBluetoothMidi private constructor(
    private val context: Context,
    private val source: AndroidMidiSource,
    private val manager: MidiManager,
    private val adapter: BluetoothAdapter,
    private val companions: CompanionDeviceManager,
    private val store: DataStore<BluetoothMidiMemory>,
) : BluetoothMidi {

    var ui: BluetoothMidiUi? = null

    override var onChange: (() -> Unit)? = null

    private val handler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var memory = BluetoothMidiMemory()

    private val reconnector = BluetoothMidiReconnector(
        scheduler = Scheduler { delay, action ->
            val runnable = Runnable(action)
            handler.postDelayed(runnable, delay)
            Cancellable { handler.removeCallbacks(runnable) }
        },
        opener = { id, result -> open(id, result) },
        onChange = { changed() },
    )

    private val stateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            reconnector.setBluetoothOn(canConnect())
            changed()
        }
    }

    init {
        source.managedBluetoothAddresses = { memory.devices.mapTo(HashSet()) { it.id } }
        source.onManagedBluetoothRemoved = { address -> reconnector.dropped(address) }
        ContextCompat.registerReceiver(
            context,
            stateReceiver,
            IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        reconnector.setBluetoothOn(canConnect())
        scope.launch {
            memory = store.data.first()
            reconnector.setDevices(memory.devices.map { it.id })
            changed()
        }
    }

    override val status: BluetoothMidiStatus
        get() = BluetoothMidiStatus(
            state = when {
                !hasConnectPermission() && (memory.permissionAsked || memory.devices.isNotEmpty()) -> BluetoothMidiState.DENIED
                !adapter.isEnabled -> BluetoothMidiState.OFF
                else -> BluetoothMidiState.ON
            },
            devices = memory.devices.map { BluetoothMidiDeviceStatus(it.id, it.name, reconnector.isConnected(it.id)) },
        )

    override fun startReading() = reconnector.start()

    override fun stopReading() = reconnector.stop()

    override fun add() {
        val screen = ui
        if (screen == null || memory.devices.size >= BluetoothMidiMemory.MAX_DEVICES) return changed()
        if (!hasConnectPermission()) {
            // Quietly: the add flow answers once, when it ends (picked, cancelled or refused).
            update(memory.copy(permissionAsked = true), notify = false)
            screen.requestConnectPermission { granted ->
                reconnector.setBluetoothOn(canConnect())
                if (granted) ensureEnabled(screen) else changed()
            }
        } else {
            ensureEnabled(screen)
        }
    }

    private fun ensureEnabled(screen: BluetoothMidiUi) {
        if (adapter.isEnabled) return associate(screen)
        screen.requestEnable { enabled -> if (enabled || adapter.isEnabled) associate(screen) else changed() }
    }

    /** Android's own picker, limited to Bluetooth LE MIDI controllers. */
    private fun associate(screen: BluetoothMidiUi) {
        val filter = BluetoothLeDeviceFilter.Builder()
            .setScanFilter(ScanFilter.Builder().setServiceUuid(ParcelUuid.fromString(MIDI_SERVICE_UUID)).build())
            .build()
        val request = AssociationRequest.Builder().addDeviceFilter(filter).setSingleDevice(false).build()
        val onSender: (IntentSender) -> Unit = { sender ->
            screen.pick(sender) { ok, data -> if (ok && data != null) picked(data) else changed() }
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                companions.associate(request, ContextCompat.getMainExecutor(context), object : CompanionDeviceManager.Callback() {
                    override fun onAssociationPending(intentSender: IntentSender) = onSender(intentSender)
                    override fun onAssociationCreated(associationInfo: AssociationInfo) = Unit // read from the result
                    override fun onFailure(error: CharSequence?) {
                        Log.w(TAG, "companion association failed: $error")
                        changed()
                    }
                })
            } else {
                @Suppress("DEPRECATION")
                companions.associate(request, object : CompanionDeviceManager.Callback() {
                    @Deprecated("Deprecated in API 33")
                    override fun onDeviceFound(chooserLauncher: IntentSender) = onSender(chooserLauncher)
                    override fun onFailure(error: CharSequence?) {
                        Log.w(TAG, "companion association failed: $error")
                        changed()
                    }
                }, handler)
            }
        } catch (e: Exception) {
            Log.w(TAG, "companion association refused", e)
            changed()
        }
    }

    /** The user picked a controller in Android's dialog. */
    private fun picked(data: Intent) {
        var address: String? = null
        var name: String? = null
        var associationId: Int? = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            data.getParcelableExtra(CompanionDeviceManager.EXTRA_ASSOCIATION, AssociationInfo::class.java)?.let { info ->
                associationId = info.id
                address = info.deviceMacAddress?.toString()
                name = info.displayName?.toString()
            }
        }
        if (address == null) {
            @Suppress("DEPRECATION")
            (data.getParcelableExtra<ScanResult>(CompanionDeviceManager.EXTRA_DEVICE))?.let { scan ->
                address = scan.device.address
                name = scan.scanRecord?.deviceName ?: runCatching { scan.device.name }.getOrNull()
            }
        }
        val id = address ?: return changed()
        if (name.isNullOrBlank()) name = runCatching { adapter.getRemoteDevice(id.uppercase()).name }.getOrNull()
        val next = BluetoothMidiMemory.add(memory, id, name, associationId) ?: return changed()
        update(next)
    }

    override fun forget(id: String) {
        val entry = memory.devices.firstOrNull { it.id == id } ?: return changed()
        update(BluetoothMidiMemory.forget(memory, id))
        runCatching {
            val association = entry.associationId
            if (association != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                companions.disassociate(association)
            } else {
                @Suppress("DEPRECATION")
                companions.disassociate(id)
            }
        }.onFailure { Log.w(TAG, "disassociate $id", it) }
    }

    private fun update(next: BluetoothMidiMemory, notify: Boolean = true) {
        memory = next
        scope.launch { store.updateData { next } }
        reconnector.setDevices(next.devices.map { it.id })
        if (notify) changed()
    }

    private fun open(id: String, result: (BluetoothMidiConnection?) -> Unit) {
        if (!canConnect()) return result(null)
        val device = runCatching { adapter.getRemoteDevice(id) }.getOrNull() ?: return result(null)
        val name = memory.devices.firstOrNull { it.id == id }?.name ?: return result(null)
        try {
            manager.openBluetoothDevice(device, { midiDevice ->
                if (midiDevice == null) {
                    result(null)
                    return@openBluetoothDevice
                }
                source.addBluetooth(id, name, midiDevice)
                result(
                    BluetoothMidiConnection {
                        source.removeBluetooth(id)
                        runCatching { midiDevice.close() }
                    },
                )
            }, handler)
        } catch (e: Exception) {
            Log.w(TAG, "openBluetoothDevice $id", e)
            result(null)
        }
    }

    private fun hasConnectPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    private fun canConnect(): Boolean = hasConnectPermission() && adapter.isEnabled

    private fun changed() {
        onChange?.invoke()
    }

    /** No more page: close everything. */
    fun close() {
        reconnector.stop()
        runCatching { context.unregisterReceiver(stateReceiver) }
        source.onManagedBluetoothRemoved = null
        scope.cancel()
        ui = null
        onChange = null
    }

    companion object {
        private const val TAG = "AndroidBluetoothMidi"

        /** The Bluetooth LE MIDI service. */
        const val MIDI_SERVICE_UUID = "03B80E5A-EDE8-4B33-A751-6CE34EC4C700"

        /**
         * Null without Bluetooth LE, MIDI or companion device setup (the app then does not announce
         * "midiBluetooth").
         */
        fun create(context: Context, source: AndroidMidiSource, store: DataStore<BluetoothMidiMemory>): AndroidBluetoothMidi? {
            val pm = context.packageManager
            if (!pm.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE) ||
                !pm.hasSystemFeature(PackageManager.FEATURE_MIDI) ||
                !pm.hasSystemFeature(PackageManager.FEATURE_COMPANION_DEVICE_SETUP)
            ) {
                return null
            }
            val manager = context.getSystemService(MidiManager::class.java) ?: return null
            val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return null
            val companions = context.getSystemService(CompanionDeviceManager::class.java) ?: return null
            return AndroidBluetoothMidi(context.applicationContext, source, manager, adapter, companions, store)
        }
    }
}
