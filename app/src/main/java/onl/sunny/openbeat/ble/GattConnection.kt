package onl.sunny.openbeat.ble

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
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import onl.sunny.openbeat.protocol.CharId
import onl.sunny.openbeat.protocol.GattException
import onl.sunny.openbeat.protocol.GattLink
import onl.sunny.openbeat.protocol.GattStatusException
import onl.sunny.openbeat.protocol.Notification
import onl.sunny.openbeat.protocol.toHex
import onl.sunny.openbeat.protocol.uuid16

/**
 * One GATT connection to a watch. Android allows a single outstanding GATT operation, so every
 * operation takes [mutex] and suspends until its callback arrives.
 */
@SuppressLint("MissingPermission") // Callers check permissions before scanning or connecting.
class GattConnection(
    private val context: Context,
    private val device: BluetoothDevice,
    private val log: (String) -> Unit,
) : GattLink {
    private var gatt: BluetoothGatt? = null
    private val mutex = Mutex()

    private class Result(val status: Int, val value: ByteArray = EMPTY, val mtu: Int = 0)

    @Volatile private var pending: CompletableDeferred<Result>? = null
    private val connected = CompletableDeferred<Unit>()
    private val closed = CompletableDeferred<String>()

    private val _notifications = MutableSharedFlow<Notification>(
        // A history sync streams far faster than one reply at a time.
        extraBufferCapacity = 1024,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    override val notifications = _notifications.asSharedFlow()

    override var characteristics: List<CharId> = emptyList()
        private set

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS && newState == BluetoothProfile.STATE_CONNECTED) {
                connected.complete(Unit)
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED || status != BluetoothGatt.GATT_SUCCESS) {
                shutDown("Watch disconnected (status $status)")
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) = finish(Result(status))

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) =
            finish(Result(status))

        override fun onCharacteristicWrite(gatt: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) =
            finish(Result(status))

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) = finish(Result(status, mtu = mtu))

        // Android 13+
        override fun onCharacteristicRead(
            gatt: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray, status: Int,
        ) = finish(Result(status, value))

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray,
        ) = received(c, value)

        // Android 12 and older
        @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
        override fun onCharacteristicRead(gatt: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) =
            finish(Result(status, c.value ?: EMPTY))

        @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
        override fun onCharacteristicChanged(gatt: BluetoothGatt, c: BluetoothGattCharacteristic) =
            received(c, c.value?.copyOf() ?: EMPTY)
    }

    private fun finish(result: Result) {
        pending?.complete(result)
    }

    private fun received(c: BluetoothGattCharacteristic, value: ByteArray) {
        log("<- ${c.shortName} ${value.toHex()}")
        _notifications.tryEmit(Notification(c.uuid, value))
    }

    /** Connects and discovers services, waiting [settleMs] in between as the watches need. */
    suspend fun open(settleMs: Long) {
        gatt = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
            ?: throw GattException("Bluetooth is unavailable")
        try {
            withTimeout(CONNECT_TIMEOUT_MS) { connected.await() }
        } catch (_: TimeoutCancellationException) {
            throw GattException("The watch did not answer")
        }
        delay(settleMs)
        operation("Service discovery") { it.discoverServices() }
        characteristics = gatt?.services.orEmpty().flatMap { service ->
            service.characteristics.map { CharId(service.uuid, it.uuid) }
        }
        log("Services: " + gatt?.services.orEmpty().joinToString { it.uuid.shortName })
    }

    override suspend fun enableNotifications(id: CharId) {
        val c = find(id)
        val g = gatt ?: throw GattException("Not connected")
        val descriptor = c.getDescriptor(CLIENT_CONFIG)
        if (descriptor == null || !g.setCharacteristicNotification(c, true)) {
            throw GattStatusException("${c.shortName} does not support notifications")
        }
        operation("Subscribe ${c.shortName}") {
            val value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                it.writeDescriptor(descriptor, value) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                descriptor.value = value
                @Suppress("DEPRECATION")
                it.writeDescriptor(descriptor)
            }
        }
    }

    override suspend fun read(id: CharId): ByteArray {
        val c = find(id)
        val value = operation("Read ${c.shortName}") { it.readCharacteristic(c) }.value
        log("<- ${c.shortName} (read) ${value.toHex()}")
        return value
    }

    override suspend fun write(id: CharId, value: ByteArray, withResponse: Boolean) {
        val c = find(id)
        // Honour what the characteristic really supports over what the protocol prefers.
        val canRespond = c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0
        val canSkip = c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0
        val type = if ((withResponse && canRespond) || !canSkip) {
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        } else {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        }
        // Watch faces go out in thousands of long packets, so only their start is logged.
        log("-> ${c.shortName} " + if (value.size > LOG_BYTES) "${value.copyOf(LOG_BYTES).toHex()} … (${value.size} bytes)" else value.toHex())
        operation("Write ${c.shortName}") {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                it.writeCharacteristic(c, value, type) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                c.value = value
                c.writeType = type
                @Suppress("DEPRECATION")
                it.writeCharacteristic(c)
            }
        }
    }

    override suspend fun requestMtu(mtu: Int): Int {
        val actual = operation("MTU $mtu") { it.requestMtu(mtu) }.mtu
        log("MTU is $actual")
        return actual
    }

    /** Suspends until the connection ends and returns the reason. */
    suspend fun awaitClosed(): String = closed.await()

    fun close() = shutDown("Closed")

    private fun shutDown(reason: String) {
        if (!closed.complete(reason)) return
        val error = GattException(reason)
        connected.completeExceptionally(error)
        pending?.completeExceptionally(error)
        gatt?.disconnect()
        gatt?.close()
        gatt = null
    }

    private suspend fun operation(name: String, start: (BluetoothGatt) -> Boolean): Result = mutex.withLock {
        val result = CompletableDeferred<Result>()
        pending = result
        try {
            if (closed.isCompleted) throw GattException(closed.await())
            val g = gatt ?: throw GattException("Not connected")
            if (!start(g)) throw GattException("$name could not be started")
            val done = withTimeout(OPERATION_TIMEOUT_MS) { result.await() }
            if (done.status != BluetoothGatt.GATT_SUCCESS) {
                log("$name failed (status ${done.status})")
                throw GattStatusException("$name failed (status ${done.status})")
            }
            done
        } catch (_: TimeoutCancellationException) {
            // A late callback would be mistaken for the next operation's, so give up on the link.
            shutDown("$name timed out")
            throw GattException("$name timed out")
        } finally {
            pending = null
        }
    }

    private fun find(id: CharId): BluetoothGattCharacteristic =
        gatt?.getService(id.service)?.getCharacteristic(id.characteristic)
            ?: throw GattException("Watch has no characteristic ${id.characteristic}")

    private val BluetoothGattCharacteristic.shortName get() = uuid.shortName
    private val java.util.UUID.shortName get() = toString().substring(4, 8)

    private companion object {
        val EMPTY = ByteArray(0)
        const val LOG_BYTES = 20
        val CLIENT_CONFIG = uuid16(0x2902)
        const val CONNECT_TIMEOUT_MS = 20_000L
        const val OPERATION_TIMEOUT_MS = 8_000L
    }
}
