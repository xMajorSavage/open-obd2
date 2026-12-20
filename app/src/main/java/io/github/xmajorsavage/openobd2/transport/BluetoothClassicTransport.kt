package io.github.xmajorsavage.openobd2.transport

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID

/**
 * Bluetooth Classic (SPP / RFCOMM) ELM327 adapter, e.g. most cheap "OBDII" Bluetooth adapters.
 * The device must already be paired in Android's Bluetooth settings (PIN usually 1234 or 0000).
 */
@SuppressLint("MissingPermission")
class BluetoothClassicTransport(
    private val adapter: BluetoothAdapter?,
    private val device: BluetoothDevice,
) : StreamTransport("Bluetooth: " + (runCatching { device.name }.getOrNull() ?: device.address)) {

    private var socket: BluetoothSocket? = null

    override fun openStreams(): Pair<InputStream, OutputStream> {
        adapter?.cancelDiscovery()
        val s = device.createRfcommSocketToServiceRecord(SPP_UUID)
        socket = s
        s.connect()
        return s.inputStream to s.outputStream
    }

    override fun closeStreams() {
        socket?.close()
        socket = null
    }

    companion object {
        /** Standard Serial Port Profile UUID. */
        val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    }
}
