package io.github.xmajorsavage.openobd2.transport

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import android.os.Build
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.util.UUID

/**
 * Bluetooth Low Energy ELM327 adapter.
 *
 * Most BLE adapters expose a vendor serial service:
 *  - FFF0 service with FFF1 (notify) and FFF2 (write)
 *  - FFE0 service with FFE1 (notify + write)
 *  - Nordic UART service (6E400001-...)
 * The first matching pair found after service discovery is used.
 */
@SuppressLint("MissingPermission")
class BleTransport(
    private val context: Context,
    private val device: BluetoothDevice,
) : ObdTransport {

    override val name: String = "BLE: " + (runCatching { device.name }.getOrNull() ?: device.address)

    private val _connectionState = MutableStateFlow(ConnectionState.DISCONNECTED)
    override val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    private val mutex = Mutex()
    private var gatt: BluetoothGatt? = null
    private var writeChar: BluetoothGattCharacteristic? = null
    private var notifyChar: BluetoothGattCharacteristic? = null
    private var ready = CompletableDeferred<Unit>()
    private val incoming = Channel<ByteArray>(Channel.UNLIMITED)
    private var mtu = 23

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                g.requestMtu(185)
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                if (!ready.isCompleted) ready.completeExceptionally(TransportException("BLE disconnected (status " + status + ")"))
                if (_connectionState.value == ConnectionState.CONNECTED) _connectionState.value = ConnectionState.ERROR
            }
        }

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
                this@BleTransport.mtu = mtu
            g.discoverServices()
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            val pair = findSerialCharacteristics(g)
            if (pair == null) {
                ready.completeExceptionally(TransportException("No ELM327 serial service (FFF0/FFE0/Nordic UART) found on this BLE device"))
                return
            }
            writeChar = pair.first
            notifyChar = pair.second
            g.setCharacteristicNotification(pair.second, true)
            val cccd = pair.second.getDescriptor(CCCD_UUID)
            if (cccd == null) {
                ready.complete(Unit)
                return
            }
            val value = if (pair.second.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0) {
                BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            } else {
                BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                g.writeDescriptor(cccd, value)
            } else {
                @Suppress("DEPRECATION")
                cccd.value = value
                @Suppress("DEPRECATION")
                g.writeDescriptor(cccd)
            }
        }

        override fun onDescriptorWrite(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                if (!ready.isCompleted) ready.complete(Unit)
            } else if (!ready.isCompleted) {
                ready.completeExceptionally(TransportException("Could not enable BLE notifications (status " + status + ")"))
            }
        }

        @Deprecated("Deprecated in API 33")
        override fun onCharacteristicChanged(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                @Suppress("DEPRECATION")
                characteristic.value?.let { incoming.trySend(it.copyOf()) }
            }
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) {
            incoming.trySend(value.copyOf())
        }
    }

    override suspend fun connect() = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (_connectionState.value == ConnectionState.CONNECTED) return@withLock
            _connectionState.value = ConnectionState.CONNECTING
            ready = CompletableDeferred()
            try {
                gatt = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
                    ?: throw TransportException("connectGatt returned null")
                withTimeout(20_000) { ready.await() }
                _connectionState.value = ConnectionState.CONNECTED
            } catch (e: Exception) {
                closeGatt()
                _connectionState.value = ConnectionState.ERROR
                throw if (e is TransportException) e else TransportException("BLE connect failed: " + (e.message ?: e.javaClass.simpleName), e)
            }
        }
    }

    override suspend fun disconnect() = withContext(Dispatchers.IO) {
        mutex.withLock {
            closeGatt()
            _connectionState.value = ConnectionState.DISCONNECTED
        }
    }

    private fun closeGatt() {
        runCatching { gatt?.disconnect() }
        runCatching { gatt?.close() }
        gatt = null
        writeChar = null
        notifyChar = null
    }

    override suspend fun sendCommand(cmd: String): String = withContext(Dispatchers.IO) {
        mutex.withLock {
            val g = gatt
            val w = writeChar
            if (_connectionState.value != ConnectionState.CONNECTED || g == null || w == null) {
                throw TransportException("Not connected")
            }
            while (incoming.tryReceive().isSuccess) { /* drop stale data */ }
            val bytes = (cmd.trim() + "\r").toByteArray(Charsets.US_ASCII)
            val chunkSize = (mtu - 3).coerceAtLeast(20)
            val noResponse = w.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0
            val writeType = if (noResponse) BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE else BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            for (chunk in bytes.toList().chunked(chunkSize)) {
                val data = chunk.toByteArray()
                val ok = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    g.writeCharacteristic(w, data, writeType) == BluetoothStatusCodes.SUCCESS
                } else {
                    @Suppress("DEPRECATION")
                    w.writeType = writeType
                    @Suppress("DEPRECATION")
                    w.value = data
                    @Suppress("DEPRECATION")
                    g.writeCharacteristic(w)
                }
                if (!ok) throw TransportException("BLE write failed")
                kotlinx.coroutines.delay(20)
            }
            val sb = StringBuilder()
            try {
                withTimeout(8_000) {
                    while (true) {
                        val part = incoming.receive()
                        sb.append(String(part, Charsets.US_ASCII))
                        val idx = sb.indexOf(">")
                        if (idx >= 0) return@withTimeout
                    }
                }
            } catch (e: Exception) {
                throw TransportException("No response from BLE adapter for '" + cmd + "'", e)
            }
            sb.substring(0, sb.indexOf(">"))
        }
    }

    private fun findSerialCharacteristics(g: BluetoothGatt): Pair<BluetoothGattCharacteristic, BluetoothGattCharacteristic>? {
        // Known service -> (write, notify) characteristic UUIDs
        val known = listOf(
            Triple(uuid16("FFF0"), uuid16("FFF2"), uuid16("FFF1")),
            Triple(uuid16("FFE0"), uuid16("FFE1"), uuid16("FFE1")),
            Triple(
                UUID.fromString("6E400001-B5A3-F393-E0A9-E50E24DCCA9E"),
                UUID.fromString("6E400002-B5A3-F393-E0A9-E50E24DCCA9E"),
                UUID.fromString("6E400003-B5A3-F393-E0A9-E50E24DCCA9E"),
            ),
        )
        for ((serviceId, writeId, notifyId) in known) {
            val service = g.getService(serviceId) ?: continue
            val w = service.getCharacteristic(writeId) ?: continue
            val n = service.getCharacteristic(notifyId) ?: continue
            return w to n
        }
        // Fallback: any service that has a writable characteristic and a notifiable one.
        for (service in g.services) {
            val w = service.characteristics.firstOrNull {
                it.properties and (BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0
            }
            val n = service.characteristics.firstOrNull {
                it.properties and (BluetoothGattCharacteristic.PROPERTY_NOTIFY or BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0
            }
            if (w != null && n != null && !service.uuid.toString().startsWith("0000180")) return w to n
        }
        return null
    }

    companion object {
        val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805F9B34FB")

        fun uuid16(short: String): UUID = UUID.fromString("0000" + short + "-0000-1000-8000-00805F9B34FB")
    }
}
