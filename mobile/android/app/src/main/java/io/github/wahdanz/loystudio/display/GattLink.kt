package io.github.wahdanz.loystudio.display

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import android.os.Build
import android.util.Log
import io.github.wahdanz.loystudio.protocol.BLE_NOTIFY_CHAR_UUID
import io.github.wahdanz.loystudio.protocol.BLE_SERVICE_UUID
import io.github.wahdanz.loystudio.protocol.BLE_WRITE_CHAR_UUID
import io.github.wahdanz.loystudio.protocol.BleLink
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/**
 * One GATT connection to the panel, with blocking calls (Android allows one GATT operation at a
 * time, so every op waits for its callback). Call from worker threads, never the main thread.
 *
 * Bluetooth permission (BLUETOOTH_CONNECT) is requested by the app before the first connect.
 */
@SuppressLint("MissingPermission")
class GattLink(
    private val context: Context,
    private val onNotify: (ByteArray) -> Unit,
    private val onDropped: () -> Unit,
) : BleLink {
    private val tag = "LoyGatt"
    private val opLock = Object()
    private var gatt: BluetoothGatt? = null
    private var writeChar: BluetoothGattCharacteristic? = null

    @Volatile private var connected = false
    @Volatile private var closing = false
    @Volatile private var negotiatedMtu: Int? = null

    @Volatile private var connectFuture: CompletableFuture<Unit>? = null
    @Volatile private var discoverFuture: CompletableFuture<Unit>? = null
    @Volatile private var descriptorFuture: CompletableFuture<Int>? = null
    @Volatile private var mtuFuture: CompletableFuture<Int>? = null
    @Volatile private var writeFuture: CompletableFuture<Int>? = null
    @Volatile private var disconnectFuture: CompletableFuture<Unit>? = null

    var deviceId: String? = null
        private set

    override val isConnected: Boolean get() = connected
    override val mtu: Int? get() = negotiatedMtu

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                connectFuture?.complete(Unit)
                return
            }
            val wasConnected = connected
            connected = false
            connectFuture?.completeExceptionally(IllegalStateException("GATT connect failed (status $status)"))
            disconnectFuture?.complete(Unit)
            listOf(writeFuture, descriptorFuture, mtuFuture).forEach {
                it?.completeExceptionally(IllegalStateException("BLE link dropped"))
            }
            discoverFuture?.completeExceptionally(IllegalStateException("BLE link dropped"))
            if (wasConnected && !closing) {
                Log.w(tag, "link dropped (status $status)")
                g.close()
                onDropped()
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) discoverFuture?.complete(Unit)
            else discoverFuture?.completeExceptionally(IllegalStateException("Service discovery failed (status $status)"))
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            descriptorFuture?.complete(status)
        }

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
            mtuFuture?.complete(if (status == BluetoothGatt.GATT_SUCCESS) mtu else -1)
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            writeFuture?.complete(status)
        }

        @Deprecated("Android < 13")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            @Suppress("DEPRECATION")
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) c.value?.let { onNotify(it.copyOf()) }
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            onNotify(value.copyOf())
        }
    }

    private fun <T> await(f: CompletableFuture<T>, ms: Long, what: String): T = try {
        f.get(ms, TimeUnit.MILLISECONDS)
    } catch (e: java.util.concurrent.TimeoutException) {
        throw IllegalStateException("$what timed out")
    } catch (e: java.util.concurrent.ExecutionException) {
        throw (e.cause ?: e)
    }

    /** Connect, find FFF0/FFF1/FFF2, enable notifications and ask for a large MTU. */
    fun connect(address: String) {
        synchronized(opLock) {
            if (connected && deviceId == address) return
            closeQuietly()
            closing = false
            val adapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
                ?: throw IllegalStateException("This device does not support Bluetooth LE.")
            check(adapter.isEnabled) { "Bluetooth is turned off. Turn it on, then try again." }
            val device = adapter.getRemoteDevice(address)
            var lastError: Throwable? = null
            // Status 133 on the first attempt is common on Android; one retry clears it.
            for (attempt in 1..2) {
                try {
                    openLink(device)
                    deviceId = address
                    return
                } catch (e: Throwable) {
                    lastError = e
                    closeQuietly()
                    Thread.sleep(600)
                }
            }
            throw lastError ?: IllegalStateException("Could not connect")
        }
    }

    private fun openLink(device: BluetoothDevice) {
        connectFuture = CompletableFuture()
        val g = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
        gatt = g
        // "not found" also lets the JS side show its DisplayNotAdvertising help text.
        await(connectFuture!!, 10_000, "Display not found over Bluetooth: connecting")

        discoverFuture = CompletableFuture()
        check(g.discoverServices()) { "Service discovery did not start" }
        await(discoverFuture!!, 10_000, "Service discovery")
        val service = g.getService(UUID.fromString(BLE_SERVICE_UUID))
            ?: throw IllegalStateException("This device is not a LOY display (no FFF0 service).")
        val notifyChar = service.getCharacteristic(UUID.fromString(BLE_NOTIFY_CHAR_UUID))
            ?: throw IllegalStateException("Display has no FFF1 characteristic")
        writeChar = service.getCharacteristic(UUID.fromString(BLE_WRITE_CHAR_UUID))
            ?: throw IllegalStateException("Display has no FFF2 characteristic")

        mtuFuture = CompletableFuture()
        if (g.requestMtu(247)) {
            val m = runCatching { await(mtuFuture!!, 3000, "MTU") }.getOrDefault(-1)
            negotiatedMtu = if (m > 0) m else null
        }
        g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)

        check(g.setCharacteristicNotification(notifyChar, true)) { "Could not enable notifications" }
        val cccd = notifyChar.getDescriptor(UUID.fromString("00002902-0000-1000-8000-00805f9b34fb"))
        if (cccd != null) {
            val value = if (notifyChar.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0) {
                BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            } else {
                BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
            }
            descriptorFuture = CompletableFuture()
            val started = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                g.writeDescriptor(cccd, value) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                cccd.value = value
                @Suppress("DEPRECATION")
                g.writeDescriptor(cccd)
            }
            check(started) { "Could not subscribe to display notifications" }
            await(descriptorFuture!!, 3000, "Subscribing to notifications")
        }
        connected = true
        Log.i(tag, "connected, mtu=$negotiatedMtu")
    }

    override fun write(chunk: ByteArray, withResponse: Boolean) {
        synchronized(opLock) {
            val g = gatt
            val c = writeChar
            check(connected && g != null && c != null) { "Not connected to BLE display" }
            val type = if (withResponse) BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT else BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
            // A busy stack (status ERROR_GATT_WRITE_REQUEST_BUSY) clears within a few ms.
            for (attempt in 1..20) {
                val f = CompletableFuture<Int>()
                writeFuture = f
                val started = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    g.writeCharacteristic(c, chunk, type) == BluetoothStatusCodes.SUCCESS
                } else {
                    @Suppress("DEPRECATION")
                    c.writeType = type
                    @Suppress("DEPRECATION")
                    c.value = chunk
                    @Suppress("DEPRECATION")
                    g.writeCharacteristic(c)
                }
                if (!started) {
                    check(connected) { "BLE link dropped" }
                    Thread.sleep(5)
                    continue
                }
                val status = await(f, 3000, "BLE write")
                check(status == BluetoothGatt.GATT_SUCCESS) { "BLE write failed (status $status)" }
                return
            }
            throw IllegalStateException("BLE write could not start (stack busy)")
        }
    }

    /** Graceful disconnect (CLAUDE.md #5): disconnect, wait for the callback, then close. */
    fun disconnect() {
        synchronized(opLock) {
            val g = gatt ?: return
            closing = true
            if (connected) {
                disconnectFuture = CompletableFuture()
                g.disconnect()
                runCatching { await(disconnectFuture!!, 2000, "Disconnect") }
            }
            closeQuietly()
        }
    }

    private fun closeQuietly() {
        connected = false
        runCatching { gatt?.close() }
        gatt = null
        writeChar = null
        negotiatedMtu = null
        deviceId = null
    }
}
