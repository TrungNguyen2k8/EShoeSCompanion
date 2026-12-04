package com.eshoes.companion.sensors

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import androidx.core.content.ContextCompat
import com.eshoes.companion.model.BleConnectionState
import com.eshoes.companion.model.ShoeLightMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Snapshot of the live Android BLE GATT connection to the E-ShoeS hardware.
 */
data class BleShoeTelemetry(
    val connectionState: BleConnectionState = BleConnectionState.DISCONNECTED,
    val deviceName: String = BleProtocol.DEVICE_NAME,
    val batteryPercent: Int = BleShoeManager.DEFAULT_BATTERY_PERCENT,
    val statusMessage: String? = null,
    val statusEventId: Long = 0L
)

/**
 * Real Android BLE GATT client for the E-ShoeS ESP32 peripheral.
 *
 * Handles:
 * - Runtime permission verification for Android 12+ (BLUETOOTH_SCAN + BLUETOOTH_CONNECT)
 *   and Android 8–11 (ACCESS_FINE_LOCATION)
 * - Low-latency BLE scanning with Service UUID and device name filters + 12s timeout
 * - TRANSPORT_LE GATT connection, service discovery, and CCCD notification subscription
 *   compatible with both Android 13+ (API 33+) and legacy API 26–32 BLE APIs
 * - Serialized GATT operation queue to prevent concurrent descriptor/write races
 */
class BleShoeManager(
    context: Context
) {
    private val appContext: Context = context.applicationContext
    private val bluetoothManager: BluetoothManager? =
        appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private val _telemetry = MutableStateFlow(BleShoeTelemetry())
    val telemetry: StateFlow<BleShoeTelemetry> = _telemetry.asStateFlow()

    @Volatile
    var onHardwareStateReceived: ((BleShoeStatePacket) -> Unit)? = null

    private val operationLock = Any()
    private val operationQueue = ArrayDeque<GattOperation>()
    private var isOperationInFlight: Boolean = false
    private val isScanning = AtomicBoolean(false)
    private val connectInProgress = AtomicBoolean(false)
    private val statusEventCounter = AtomicLong(0L)

    private var activeScanner: BluetoothLeScanner? = null
    private var activeScanCallback: ScanCallback? = null
    private var activeGatt: BluetoothGatt? = null
    private var commandCharacteristic: BluetoothGattCharacteristic? = null
    private var stateCharacteristic: BluetoothGattCharacteristic? = null

    private var scanTimeoutJob: Job? = null
    private var connectTimeoutJob: Job? = null
    private var activeScope: CoroutineScope? = null

    private val opTimeoutRunnable = Runnable {
        synchronized(operationLock) {
            isOperationInFlight = false
        }
        drainOperationQueue()
    }

    private sealed interface GattOperation {
        data class EnableNotifications(val descriptor: BluetoothGattDescriptor) : GattOperation
        data class WriteCommand(
            val characteristic: BluetoothGattCharacteristic,
            val payload: ByteArray
        ) : GattOperation

        data class ReadState(val characteristic: BluetoothGattCharacteristic) : GattOperation
    }

    fun hasBluetoothPermissions(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            hasPermission(Manifest.permission.BLUETOOTH_SCAN) &&
                hasPermission(Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)
        }
    }

    fun isBluetoothEnabled(): Boolean = bluetoothManager?.adapter?.isEnabled == true

    fun toggleConnection(scope: CoroutineScope) {
        when (_telemetry.value.connectionState) {
            BleConnectionState.CONNECTED,
            BleConnectionState.CONNECTING -> disconnect()
            BleConnectionState.DISCONNECTED -> connect(scope)
        }
    }

    @SuppressLint("MissingPermission")
    fun connect(scope: CoroutineScope) {
        activeScope = scope

        if (_telemetry.value.connectionState != BleConnectionState.DISCONNECTED) {
            return
        }

        if (!hasBluetoothPermissions()) {
            emitState(
                connectionState = BleConnectionState.DISCONNECTED,
                statusMessage = "Allow Bluetooth permission to connect to E-ShoeS"
            )
            return
        }

        val adapter: BluetoothAdapter? = bluetoothManager?.adapter
        if (adapter == null) {
            emitState(
                connectionState = BleConnectionState.DISCONNECTED,
                statusMessage = "Bluetooth is not supported on this device"
            )
            return
        }

        if (!adapter.isEnabled) {
            emitState(
                connectionState = BleConnectionState.DISCONNECTED,
                statusMessage = "Turn on Bluetooth to connect to E-ShoeS"
            )
            return
        }

        val scanner = adapter.bluetoothLeScanner
        if (scanner == null) {
            emitState(
                connectionState = BleConnectionState.DISCONNECTED,
                statusMessage = "Bluetooth scanner unavailable — check Bluetooth settings"
            )
            return
        }

        stopScanInternal()
        closeGattInternal()

        emitState(
            connectionState = BleConnectionState.CONNECTING,
            statusMessage = null
        )

        // Provide two separate ScanFilters (logical OR on Android) so OEM BLE stacks discover
        // E-ShoeS reliably whether the UUID or name arrives in advertising or scan response.
        val filters = listOf(
            ScanFilter.Builder()
                .setServiceUuid(ParcelUuid(BleProtocol.SERVICE_UUID))
                .build(),
            ScanFilter.Builder()
                .setDeviceName(BleProtocol.DEVICE_NAME)
                .build()
        )
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()

        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                handleScanResult(result)
            }

            override fun onBatchScanResults(results: MutableList<ScanResult>) {
                for (result in results) {
                    if (handleScanResult(result)) break
                }
            }

            override fun onScanFailed(errorCode: Int) {
                stopScanInternal()
                emitState(
                    connectionState = BleConnectionState.DISCONNECTED,
                    statusMessage = "E-ShoeS not found — check power & Bluetooth"
                )
            }
        }

        activeScanner = scanner
        activeScanCallback = callback
        isScanning.set(true)
        connectInProgress.set(false)

        try {
            scanner.startScan(filters, settings, callback)
        } catch (_: SecurityException) {
            stopScanInternal()
            emitState(
                connectionState = BleConnectionState.DISCONNECTED,
                statusMessage = "Allow Bluetooth permission to connect to E-ShoeS"
            )
            return
        } catch (_: Exception) {
            stopScanInternal()
            emitState(
                connectionState = BleConnectionState.DISCONNECTED,
                statusMessage = "E-ShoeS not found — check power & Bluetooth"
            )
            return
        }

        scanTimeoutJob?.cancel()
        scanTimeoutJob = scope.launch {
            delay(SCAN_TIMEOUT_MS)
            if (isScanning.get() && !connectInProgress.get()) {
                stopScanInternal()
                emitState(
                    connectionState = BleConnectionState.DISCONNECTED,
                    statusMessage = "E-ShoeS not found — check power & Bluetooth"
                )
            }
        }
    }

    fun disconnect() {
        val wasConnectedOrConnecting =
            _telemetry.value.connectionState != BleConnectionState.DISCONNECTED
        stopScanInternal()
        closeGattInternal()
        if (wasConnectedOrConnecting) {
            emitState(
                connectionState = BleConnectionState.DISCONNECTED,
                statusMessage = "Disconnected from E-ShoeS"
            )
        } else {
            _telemetry.update { it.copy(connectionState = BleConnectionState.DISCONNECTED) }
        }
    }

    fun sendLightMode(mode: ShoeLightMode): Boolean {
        return sendCommandPayload(BleProtocol.encodeLightModeCommand(mode))
    }

    fun sendSosCommand(active: Boolean): Boolean {
        return sendCommandPayload(BleProtocol.encodeSosCommand(active))
    }

    fun requestStateSync(): Boolean {
        return sendCommandPayload(BleProtocol.encodeSyncRequestCommand())
    }

    fun stop() {
        stopScanInternal()
        closeGattInternal()
        onHardwareStateReceived = null
        activeScope = null
    }

    private fun sendCommandPayload(payload: ByteArray): Boolean {
        if (!hasBluetoothPermissions()) return false
        if (_telemetry.value.connectionState != BleConnectionState.CONNECTED) return false
        val char = commandCharacteristic ?: return false
        if (activeGatt == null) return false

        enqueueOperation(GattOperation.WriteCommand(char, payload))
        return true
    }

    @SuppressLint("MissingPermission")
    private fun handleScanResult(result: ScanResult): Boolean {
        if (!isScanning.get()) return false
        val device = result.device ?: return false

        val scanRecord = result.scanRecord
        val hasMatchingServiceUuid = scanRecord?.serviceUuids
            ?.any { it.uuid == BleProtocol.SERVICE_UUID } == true

        val advertisedName = scanRecord?.deviceName?.trim()
        val deviceName = try {
            device.name?.trim()
        } catch (_: SecurityException) {
            null
        }
        val hasMatchingName =
            advertisedName.equals(BleProtocol.DEVICE_NAME, ignoreCase = true) ||
                deviceName.equals(BleProtocol.DEVICE_NAME, ignoreCase = true)

        if (!hasMatchingServiceUuid && !hasMatchingName) {
            return false
        }

        if (!connectInProgress.compareAndSet(false, true)) {
            return true
        }

        stopScanInternal()
        connectToDevice(device)
        return true
    }

    @SuppressLint("MissingPermission")
    private fun connectToDevice(device: BluetoothDevice) {
        if (!hasBluetoothPermissions()) {
            connectInProgress.set(false)
            emitState(
                connectionState = BleConnectionState.DISCONNECTED,
                statusMessage = "Allow Bluetooth permission to connect to E-ShoeS"
            )
            return
        }

        closeGattInternal()
        connectInProgress.set(true)

        try {
            val gatt = device.connectGatt(
                appContext,
                false,
                gattCallback,
                BluetoothDevice.TRANSPORT_LE
            )
            if (gatt == null) {
                connectInProgress.set(false)
                emitState(
                    connectionState = BleConnectionState.DISCONNECTED,
                    statusMessage = "Could not connect to E-ShoeS — try again"
                )
                return
            }
            activeGatt = gatt
            startConnectTimeout()
        } catch (_: SecurityException) {
            connectInProgress.set(false)
            emitState(
                connectionState = BleConnectionState.DISCONNECTED,
                statusMessage = "Allow Bluetooth permission to connect to E-ShoeS"
            )
        } catch (_: Exception) {
            connectInProgress.set(false)
            emitState(
                connectionState = BleConnectionState.DISCONNECTED,
                statusMessage = "Could not connect to E-ShoeS — try again"
            )
        }
    }

    private fun startConnectTimeout() {
        connectTimeoutJob?.cancel()
        val scope = activeScope ?: return
        connectTimeoutJob = scope.launch {
            delay(CONNECT_TIMEOUT_MS)
            if (_telemetry.value.connectionState == BleConnectionState.CONNECTING) {
                closeGattInternal()
                emitState(
                    connectionState = BleConnectionState.DISCONNECTED,
                    statusMessage = "E-ShoeS connection timed out — check power & Bluetooth"
                )
            }
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {

        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (gatt !== activeGatt) {
                safeCloseGatt(gatt)
                return
            }

            if (status == BluetoothGatt.GATT_SUCCESS &&
                newState == BluetoothProfile.STATE_CONNECTED
            ) {
                try {
                    val discovered = gatt.discoverServices()
                    if (!discovered) {
                        handleConnectionLost(wasConnected = false)
                    }
                } catch (_: SecurityException) {
                    handleConnectionLost(wasConnected = false)
                }
            } else {
                val wasConnected = _telemetry.value.connectionState == BleConnectionState.CONNECTED
                handleConnectionLost(wasConnected = wasConnected)
            }
        }

        @SuppressLint("MissingPermission")
        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (gatt !== activeGatt) return

            if (status != BluetoothGatt.GATT_SUCCESS) {
                handleConnectionLost(wasConnected = false)
                return
            }

            val service = gatt.getService(BleProtocol.SERVICE_UUID)
            val cmdChar = service?.getCharacteristic(BleProtocol.COMMAND_CHAR_UUID)
            val stateChar = service?.getCharacteristic(BleProtocol.STATE_CHAR_UUID)

            if (cmdChar == null || stateChar == null) {
                closeGattInternal()
                emitState(
                    connectionState = BleConnectionState.DISCONNECTED,
                    statusMessage = "E-ShoeS service unavailable"
                )
                return
            }

            commandCharacteristic = cmdChar
            stateCharacteristic = stateChar

            try {
                gatt.setCharacteristicNotification(stateChar, true)
            } catch (_: SecurityException) {
                handleConnectionLost(wasConnected = false)
                return
            }

            val cccd = stateChar.getDescriptor(BleProtocol.CCCD_UUID)
            if (cccd != null) {
                enqueueOperation(GattOperation.EnableNotifications(cccd))
            } else {
                // Fallback if descriptor is absent on a non-standard BLE stack
                onSubscriptionReady(cmdChar, stateChar)
            }
        }

        override fun onDescriptorWrite(
            gatt: BluetoothGatt,
            descriptor: BluetoothGattDescriptor,
            status: Int
        ) {
            if (gatt !== activeGatt) return
            finishInFlightOperation()

            if (descriptor.uuid == BleProtocol.CCCD_UUID) {
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    val cmdChar = commandCharacteristic
                    val stateChar = stateCharacteristic
                    if (cmdChar != null && stateChar != null) {
                        onSubscriptionReady(cmdChar, stateChar)
                    }
                } else {
                    handleConnectionLost(wasConnected = false)
                }
            }
        }

        override fun onCharacteristicWrite(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int
        ) {
            if (gatt !== activeGatt) return
            finishInFlightOperation()
        }

        // Android 13+ (API 33+) read callback — no super call to avoid double-dispatch
        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
            status: Int
        ) {
            if (gatt !== activeGatt) return
            finishInFlightOperation()
            if (status == BluetoothGatt.GATT_SUCCESS) {
                handleIncomingCharacteristicBytes(characteristic.uuid, value)
            }
        }

        // Legacy API 26–32 read callback
        @Deprecated("Deprecated in Java")
        @Suppress("DEPRECATION")
        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int
        ) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return
            if (gatt !== activeGatt) return
            finishInFlightOperation()
            if (status == BluetoothGatt.GATT_SUCCESS) {
                handleIncomingCharacteristicBytes(characteristic.uuid, characteristic.value)
            }
        }

        // Android 13+ (API 33+) notification callback — no super call to avoid double-dispatch
        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray
        ) {
            if (gatt !== activeGatt) return
            handleIncomingCharacteristicBytes(characteristic.uuid, value)
        }

        // Legacy API 26–32 notification callback
        @Deprecated("Deprecated in Java")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic
        ) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return
            if (gatt !== activeGatt) return
            handleIncomingCharacteristicBytes(characteristic.uuid, characteristic.value)
        }
    }

    private fun onSubscriptionReady(
        cmdChar: BluetoothGattCharacteristic,
        stateChar: BluetoothGattCharacteristic
    ) {
        connectTimeoutJob?.cancel()
        connectTimeoutJob = null
        connectInProgress.set(false)

        emitState(
            connectionState = BleConnectionState.CONNECTED,
            statusMessage = "Connected to E-ShoeS"
        )

        // Request an immediate state notification and perform an initial read so the app
        // synchronizes light mode, SOS flag, and battery immediately after connecting.
        enqueueOperation(
            GattOperation.WriteCommand(cmdChar, BleProtocol.encodeSyncRequestCommand())
        )
        enqueueOperation(GattOperation.ReadState(stateChar))
    }

    private fun handleIncomingCharacteristicBytes(uuid: UUID, bytes: ByteArray?) {
        if (uuid != BleProtocol.STATE_CHAR_UUID) return
        val packet = BleProtocol.decodeStatePacket(bytes) ?: return

        _telemetry.update { current ->
            current.copy(batteryPercent = packet.batteryPercent)
        }
        onHardwareStateReceived?.invoke(packet)
    }

    private fun handleConnectionLost(wasConnected: Boolean) {
        closeGattInternal()
        emitState(
            connectionState = BleConnectionState.DISCONNECTED,
            statusMessage = if (wasConnected) {
                "Disconnected from E-ShoeS"
            } else {
                "Could not connect to E-ShoeS — try again"
            }
        )
    }

    private fun emitState(
        connectionState: BleConnectionState,
        statusMessage: String?
    ) {
        val nextEventId = if (statusMessage != null) {
            statusEventCounter.incrementAndGet()
        } else {
            statusEventCounter.get()
        }
        _telemetry.update {
            it.copy(
                connectionState = connectionState,
                statusMessage = statusMessage,
                statusEventId = nextEventId
            )
        }
    }

    private fun enqueueOperation(operation: GattOperation) {
        synchronized(operationLock) {
            if (operationQueue.size >= MAX_QUEUED_OPERATIONS) {
                operationQueue.removeFirst()
            }
            operationQueue.addLast(operation)
        }
        drainOperationQueue()
    }

    private fun finishInFlightOperation() {
        mainHandler.removeCallbacks(opTimeoutRunnable)
        synchronized(operationLock) {
            isOperationInFlight = false
        }
        drainOperationQueue()
    }

    @SuppressLint("MissingPermission")
    private fun drainOperationQueue() {
        val nextOp: GattOperation = synchronized(operationLock) {
            if (isOperationInFlight || operationQueue.isEmpty()) return
            isOperationInFlight = true
            operationQueue.removeFirst()
        }

        val gatt = activeGatt
        if (gatt == null || !hasBluetoothPermissions()) {
            synchronized(operationLock) {
                isOperationInFlight = false
                operationQueue.clear()
            }
            return
        }

        mainHandler.removeCallbacks(opTimeoutRunnable)
        mainHandler.postDelayed(opTimeoutRunnable, GATT_OPERATION_TIMEOUT_MS)

        val dispatched = try {
            when (nextOp) {
                is GattOperation.EnableNotifications -> writeCccd(gatt, nextOp.descriptor)
                is GattOperation.WriteCommand -> writeCharacteristicCompat(
                    gatt,
                    nextOp.characteristic,
                    nextOp.payload
                )

                is GattOperation.ReadState -> gatt.readCharacteristic(nextOp.characteristic)
            }
        } catch (_: SecurityException) {
            false
        } catch (_: Exception) {
            false
        }

        if (!dispatched) {
            finishInFlightOperation()
        }
    }

    @SuppressLint("MissingPermission")
    private fun writeCccd(
        gatt: BluetoothGatt,
        descriptor: BluetoothGattDescriptor
    ): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val statusCode = gatt.writeDescriptor(
                descriptor,
                BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            )
            statusCode == BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION")
            descriptor.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            @Suppress("DEPRECATION")
            gatt.writeDescriptor(descriptor)
        }
    }

    @SuppressLint("MissingPermission")
    private fun writeCharacteristicCompat(
        gatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        payload: ByteArray
    ): Boolean {
        val writeType =
            if ((characteristic.properties and BluetoothGattCharacteristic.PROPERTY_WRITE) != 0) {
                BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            } else {
                BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
            }

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val statusCode = gatt.writeCharacteristic(characteristic, payload, writeType)
            statusCode == BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION")
            characteristic.writeType = writeType
            @Suppress("DEPRECATION")
            characteristic.value = payload
            @Suppress("DEPRECATION")
            gatt.writeCharacteristic(characteristic)
        }
    }

    @SuppressLint("MissingPermission")
    private fun stopScanInternal() {
        scanTimeoutJob?.cancel()
        scanTimeoutJob = null

        val wasScanning = isScanning.getAndSet(false)
        val scanner = activeScanner
        val callback = activeScanCallback
        activeScanner = null
        activeScanCallback = null

        if (wasScanning && scanner != null && callback != null && hasBluetoothPermissions()) {
            try {
                scanner.stopScan(callback)
            } catch (_: SecurityException) {
                // Ignore if permission revoked while stopping scan
            } catch (_: Exception) {
                // Ignore if adapter turned off mid-scan
            }
        }
    }

    private fun closeGattInternal() {
        connectTimeoutJob?.cancel()
        connectTimeoutJob = null
        connectInProgress.set(false)
        mainHandler.removeCallbacks(opTimeoutRunnable)

        synchronized(operationLock) {
            operationQueue.clear()
            isOperationInFlight = false
        }

        val gatt = activeGatt
        activeGatt = null
        commandCharacteristic = null
        stateCharacteristic = null

        if (gatt != null) {
            safeCloseGatt(gatt)
        }
    }

    @SuppressLint("MissingPermission")
    private fun safeCloseGatt(gatt: BluetoothGatt) {
        try {
            gatt.disconnect()
        } catch (_: SecurityException) {
            // Ignore cleanup exception
        } catch (_: Exception) {
            // Ignore cleanup exception
        }
        try {
            gatt.close()
        } catch (_: Exception) {
            // Ignore cleanup exception
        }
    }

    private fun hasPermission(permission: String): Boolean {
        return ContextCompat.checkSelfPermission(appContext, permission) ==
            PackageManager.PERMISSION_GRANTED
    }

    companion object {
        const val DEFAULT_BATTERY_PERCENT = 88
        private const val SCAN_TIMEOUT_MS = 12_000L
        private const val CONNECT_TIMEOUT_MS = 12_000L
        private const val GATT_OPERATION_TIMEOUT_MS = 2_500L
        private const val MAX_QUEUED_OPERATIONS = 12
    }
}
