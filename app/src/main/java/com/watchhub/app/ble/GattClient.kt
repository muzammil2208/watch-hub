package com.watchhub.app.ble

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
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.util.UUID

/**
 * Minimal coroutine wrapper around BluetoothGatt: one operation at a time, notifications as a channel.
 * Callers must hold BLUETOOTH_CONNECT.
 */
@SuppressLint("MissingPermission")
class GattClient(private val context: Context) {
    private var gatt: BluetoothGatt? = null
    private val opLock = Mutex()
    @Volatile private var pending: CompletableDeferred<Int>? = null
    @Volatile private var connecting: CompletableDeferred<Unit>? = null

    /** Notifications as (characteristic UUID, value). */
    val notifications = Channel<Pair<UUID, ByteArray>>(Channel.UNLIMITED)

    @Volatile var mtu = 23
        private set
    @Volatile var connected = false
        private set

    /** Completes when an established connection drops. */
    val disconnected = CompletableDeferred<Unit>()

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                connected = true
                connecting?.complete(Unit)
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                if (connected) disconnected.complete(Unit)
                connected = false
                val e = IOException("Watch disconnected (status $status)")
                connecting?.completeExceptionally(e)
                pending?.completeExceptionally(e)
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) { pending?.complete(status) }

        override fun onMtuChanged(g: BluetoothGatt, value: Int, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) mtu = value
            pending?.complete(status)
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            pending?.complete(status)
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            pending?.complete(status)
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            trace("<- ${c.uuid.toString().take(8)} ${traceHex(c.uuid, value)}")
            notifications.trySend(c.uuid to value.copyOf())
        }

        @Deprecated("Used below Android 13")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT < 33) {
                @Suppress("DEPRECATION")
                val v = c.value ?: return
                notifications.trySend(c.uuid to v.copyOf())
            }
        }
    }

    private suspend fun op(name: String, timeoutMs: Long = 10_000, start: (BluetoothGatt) -> Boolean): Int =
        opLock.withLock {
            val g = gatt ?: throw IOException("Not connected")
            val d = CompletableDeferred<Int>()
            pending = d
            try {
                if (!start(g)) throw IOException("Could not start $name")
                withTimeout(timeoutMs) { d.await() }
            } finally {
                pending = null
            }
        }

    suspend fun connect(device: BluetoothDevice) {
        // Android often fails a first LE connect with status 133; a fresh attempt usually works.
        var lastError: Exception? = null
        for (attempt in 1..3) {
            val d = CompletableDeferred<Unit>()
            connecting = d
            gatt = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
                ?: throw IOException("Could not open a Bluetooth connection")
            try {
                withTimeout(25_000) { d.await() }
                lastError = null
                break
            } catch (e: Exception) {
                lastError = e
                trace("connect attempt $attempt failed: ${e.message}")
                runCatching { gatt?.close() }
                gatt = null
                delay(1_500L * attempt)
            }
        }
        lastError?.let { throw it }
        delay(400)
        val status = op("service discovery", 20_000) { it.discoverServices() }
        if (status != BluetoothGatt.GATT_SUCCESS) throw IOException("Service discovery failed ($status)")
        runCatching { op("MTU request") { it.requestMtu(247) } }
    }

    private fun find(uuid: UUID): BluetoothGattCharacteristic? =
        gatt?.services?.asSequence()?.flatMap { it.characteristics.asSequence() }?.firstOrNull { it.uuid == uuid }

    fun has(uuid: UUID): Boolean = find(uuid) != null

    suspend fun enableNotifications(uuid: UUID) {
        val c = find(uuid) ?: throw IOException("Watch has no characteristic $uuid")
        val g = gatt ?: throw IOException("Not connected")
        g.setCharacteristicNotification(c, true)
        val cccd = c.getDescriptor(CCCD) ?: return
        val value = if (c.properties and BluetoothGattCharacteristic.PROPERTY_INDICATE != 0 &&
            c.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY == 0
        ) BluetoothGattDescriptor.ENABLE_INDICATION_VALUE else BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        val status = op("enable notifications") { gg ->
            if (Build.VERSION.SDK_INT >= 33) {
                gg.writeDescriptor(cccd, value) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                cccd.value = value
                @Suppress("DEPRECATION")
                gg.writeDescriptor(cccd)
            }
        }
        if (status != BluetoothGatt.GATT_SUCCESS) throw IOException("Could not enable notifications ($status)")
    }

    suspend fun write(uuid: UUID, data: ByteArray) {
        val c = find(uuid) ?: throw IOException("Watch has no characteristic $uuid")
        trace("-> ${uuid.toString().take(8)} ${traceHex(uuid, data)}")
        val type = if (c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0)
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT else BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        val status = op("write") { g ->
            if (Build.VERSION.SDK_INT >= 33) {
                g.writeCharacteristic(c, data, type) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                c.writeType = type
                @Suppress("DEPRECATION")
                c.value = data
                @Suppress("DEPRECATION")
                g.writeCharacteristic(c)
            }
        }
        if (status != BluetoothGatt.GATT_SUCCESS) throw IOException("Write failed ($status)")
    }

    fun close() {
        runCatching { gatt?.disconnect() }
        runCatching { gatt?.close() }
        gatt = null
        connected = false
        disconnected.complete(Unit)
        notifications.close()
    }

    /** Debug builds only: every frame to logcat (tag WatchHubBleRaw). The shell's pairing secret is hidden. */
    private val debuggable = context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0
    private fun trace(line: String) { if (debuggable) android.util.Log.d("WatchHubBleRaw", line) }
    private fun traceHex(uuid: UUID, v: ByteArray): String =
        if (uuid.toString().startsWith("77d4ff02")) "[shell reply, ${v.size} bytes]"
        else v.joinToString("") { "%02x".format(it) }

    companion object {
        private val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }
}
