package br.com.moonaudio.moonlightcontrol.midi

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.content.Context
import android.content.pm.PackageManager
import android.media.midi.MidiDevice
import android.media.midi.MidiDeviceInfo
import android.media.midi.MidiManager
import android.media.midi.MidiOutputPort
import android.media.midi.MidiReceiver
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import br.com.moonaudio.moonlightcontrol.shared.MidiDeviceDescription
import br.com.moonaudio.moonlightcontrol.shared.MidiHandle
import br.com.moonaudio.moonlightcontrol.shared.MidiPortNames
import br.com.moonaudio.moonlightcontrol.shared.MidiSource
import java.util.concurrent.Executor

/**
 * Controllers through Android's `android.media.midi` (USB, and Bluetooth devices already opened by
 * the system or by this app). Virtual devices (other apps) are left out. All callbacks on [handler]'s
 * thread (the main thread); bytes arrive on MIDI threads.
 */
class AndroidMidiSource(
    private val manager: MidiManager,
    private val handler: Handler = Handler(Looper.getMainLooper()),
) : MidiSource {

    private val infos = HashMap<String, MidiDeviceInfo>()
    private var callback: MidiManager.DeviceCallback? = null
    private var listener: MidiSource.Listener? = null
    private val executor = Executor { handler.post(it) }

    /** Bluetooth controllers opened by this app (part B): name and the opened device, by port id. */
    private class External(val name: String, val device: MidiDevice, val address: String)

    private val externals = LinkedHashMap<String, External>()

    /**
     * Addresses of the Bluetooth controllers this app opens itself (remembered ones). Android also
     * announces them through the device callback: they are never reported (or opened) a second time
     * from there; their disappearance is passed to [onManagedBluetoothRemoved] (connection lost).
     */
    var managedBluetoothAddresses: () -> Set<String> = { emptySet() }
    var onManagedBluetoothRemoved: ((address: String) -> Unit)? = null

    override fun watch(listener: MidiSource.Listener) {
        unwatch()
        this.listener = listener
        val cb = object : MidiManager.DeviceCallback() {
            override fun onDeviceAdded(device: MidiDeviceInfo) = report(device, listener)

            override fun onDeviceRemoved(device: MidiDeviceInfo) {
                val address = bluetoothAddressOf(device)
                if (address != null && address in managedBluetoothAddresses()) {
                    onManagedBluetoothRemoved?.invoke(address)
                    return
                }
                val id = device.id.toString()
                if (infos.remove(id) != null) listener.onDeviceRemoved(id)
            }
        }
        callback = cb
        // Register first, then list: a device plugged in between is reported once (the session
        // ignores an id it already has).
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            manager.registerDeviceCallback(MidiManager.TRANSPORT_MIDI_BYTE_STREAM, executor, cb)
            manager.getDevicesForTransport(MidiManager.TRANSPORT_MIDI_BYTE_STREAM).forEach { report(it, listener) }
        } else {
            @Suppress("DEPRECATION")
            manager.registerDeviceCallback(cb, handler)
            @Suppress("DEPRECATION")
            manager.devices.forEach { report(it, listener) }
        }
        externals.forEach { (id, e) -> listener.onDeviceAdded(MidiDeviceDescription(id, e.name)) }
    }

    override fun unwatch() {
        callback?.let { manager.unregisterDeviceCallback(it) }
        callback = null
        listener = null
        infos.clear()
    }

    /** A Bluetooth controller this app opened (part B) is now readable under [name]. */
    fun addBluetooth(address: String, name: String, device: MidiDevice) {
        val id = bluetoothPortId(address)
        externals[id] = External(name, device, address)
        listener?.onDeviceAdded(MidiDeviceDescription(id, name))
    }

    /** The Bluetooth controller [address] is closed or lost. */
    fun removeBluetooth(address: String) {
        val id = bluetoothPortId(address)
        if (externals.remove(id) != null) listener?.onDeviceRemoved(id)
    }

    private fun report(info: MidiDeviceInfo, listener: MidiSource.Listener) {
        if (info.type == MidiDeviceInfo.TYPE_VIRTUAL || info.outputPortCount == 0) return
        val address = bluetoothAddressOf(info)
        if (address != null && address in managedBluetoothAddresses()) return // opened by part B
        val id = info.id.toString()
        if (id in infos) return
        infos[id] = info
        listener.onDeviceAdded(MidiDeviceDescription(id, nameOf(info)))
    }

    override fun open(
        id: String,
        receiverFor: (port: Int) -> (ByteArray, Int, Int) -> Unit,
        opened: (MidiHandle?) -> Unit,
    ) {
        externals[id]?.let { external ->
            // Already opened by part B, which owns the device: only its ports are ours to close.
            val ports = openOutputs(external.device, receiverFor)
            opened(MidiHandle { ports.forEach { runCatching { it.close() } } })
            return
        }
        val info = infos[id] ?: return opened(null)
        manager.openDevice(info, { device: MidiDevice? ->
            if (device == null) {
                opened(null)
                return@openDevice
            }
            val ports = openOutputs(device, receiverFor)
            opened(
                MidiHandle {
                    ports.forEach { runCatching { it.close() } }
                    runCatching { device.close() }
                },
            )
        }, handler)
    }

    /**
     * Every output port: it is not known which one a controller's pads use. The ports of one device
     * are delivered one at a time (the session filters copies across them).
     */
    private fun openOutputs(
        device: MidiDevice,
        receiverFor: (port: Int) -> (ByteArray, Int, Int) -> Unit,
    ): List<MidiOutputPort> {
        val deviceLock = Any()
        return (0 until device.info.outputPortCount).mapNotNull { index ->
            val port: MidiOutputPort = device.openOutputPort(index) ?: return@mapNotNull null
            val receive = receiverFor(index)
            port.connect(object : MidiReceiver() {
                override fun onSend(msg: ByteArray, offset: Int, count: Int, timestamp: Long) {
                    synchronized(deviceLock) { receive(msg, offset, count) }
                }
            })
            port
        }
    }

    companion object {
        private const val TAG = "AndroidMidiSource"

        /** Null when the device cannot do MIDI (no FEATURE_MIDI): the app then does not announce "midi". */
        fun create(context: Context): AndroidMidiSource? {
            if (!context.packageManager.hasSystemFeature(PackageManager.FEATURE_MIDI)) return null
            val manager = context.getSystemService(MidiManager::class.java) ?: return null
            return AndroidMidiSource(manager)
        }

        /**
         * The controller's name: product, then name, then (Bluetooth) the device's own name. Never a
         * connection number: the server remembers a controller by this name (BRIEF §6).
         */
        fun nameOf(info: MidiDeviceInfo): String {
            val props: Bundle = info.properties
            val bluetoothName = if (info.type == MidiDeviceInfo.TYPE_BLUETOOTH) bluetoothName(props) else null
            val name = MidiPortNames.baseName(
                props.getString(MidiDeviceInfo.PROPERTY_PRODUCT),
                props.getString(MidiDeviceInfo.PROPERTY_NAME),
                bluetoothName,
            )
            Log.i(
                TAG,
                "MIDI device ${info.id} type=${info.type} product='${props.getString(MidiDeviceInfo.PROPERTY_PRODUCT)}' " +
                    "name='${props.getString(MidiDeviceInfo.PROPERTY_NAME)}' manufacturer='" +
                    "${props.getString(MidiDeviceInfo.PROPERTY_MANUFACTURER)}' outputs=${info.outputPortCount} -> '$name'",
            )
            return name
        }

        @SuppressLint("MissingPermission") // BLUETOOTH_CONNECT may be missing: then there is no Bluetooth name.
        private fun bluetoothName(props: Bundle): String? = runCatching { bluetoothDeviceOf(props)?.name }.getOrNull()

        private fun bluetoothDeviceOf(props: Bundle): BluetoothDevice? = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                props.getParcelable(MidiDeviceInfo.PROPERTY_BLUETOOTH_DEVICE, BluetoothDevice::class.java)
            } else {
                @Suppress("DEPRECATION")
                props.getParcelable(MidiDeviceInfo.PROPERTY_BLUETOOTH_DEVICE)
            }
        }.getOrNull()

        /** The Bluetooth address of a Bluetooth MIDI device (upper case), null for others. */
        fun bluetoothAddressOf(info: MidiDeviceInfo): String? {
            if (info.type != MidiDeviceInfo.TYPE_BLUETOOTH) return null
            return bluetoothDeviceOf(info.properties)?.address?.uppercase()
        }

        /** The session's id of a Bluetooth controller opened by part B (apart from MidiDeviceInfo ids). */
        fun bluetoothPortId(address: String): String = "bt:$address"
    }
}
