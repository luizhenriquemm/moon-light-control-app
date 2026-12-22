package br.com.moonaudio.moonlightcontrol.midi

import android.content.Context
import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStore
import androidx.datastore.core.Serializer
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.dataStore
import br.com.moonaudio.moonlightcontrol.shared.BluetoothMidiMemory
import java.io.InputStream
import java.io.OutputStream

/** The Bluetooth controllers this app remembers (address, name), apart from the server's list. */
object BluetoothMidiMemorySerializer : Serializer<BluetoothMidiMemory> {
    override val defaultValue: BluetoothMidiMemory = BluetoothMidiMemory()

    override suspend fun readFrom(input: InputStream): BluetoothMidiMemory =
        BluetoothMidiMemory.decode(input.readBytes().decodeToString())
            ?: throw CorruptionException("Unreadable Bluetooth MIDI file")

    override suspend fun writeTo(t: BluetoothMidiMemory, output: OutputStream) {
        output.write(BluetoothMidiMemory.encode(t).encodeToByteArray())
    }
}

val Context.bluetoothMidiDataStore: DataStore<BluetoothMidiMemory> by dataStore(
    fileName = "bluetooth_midi.json",
    serializer = BluetoothMidiMemorySerializer,
    corruptionHandler = ReplaceFileCorruptionHandler { BluetoothMidiMemory() },
)
