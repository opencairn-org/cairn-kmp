package org.opencairn.cairn.android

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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.opencairn.cairn.core.common.logger
import org.opencairn.cairn.core.domain.model.LocationFix
import org.opencairn.cairn.core.domain.model.SensorDevice
import org.opencairn.cairn.core.domain.model.SensorStatus
import org.opencairn.cairn.core.domain.recording.CrankCadence
import org.opencairn.cairn.core.domain.recording.CrankCount
import org.opencairn.cairn.core.domain.recording.SensorKind
import org.opencairn.cairn.core.domain.recording.SensorLog
import org.opencairn.cairn.core.domain.recording.parseCscCrank
import org.opencairn.cairn.core.domain.recording.parseHeartRate
import org.opencairn.cairn.core.domain.recording.parsePower
import org.opencairn.cairn.core.domain.recording.parsePowerCrank
import org.opencairn.cairn.core.domain.recording.parseRunningCadence
import java.util.UUID

/**
 * Heart rate, cadence and power from Bluetooth Low Energy sensors that follow the standard
 * profiles. Holds a connection to the chosen sensors while [setActive] is on; the system
 * reconnects one that was out of reach. Everything but [stamp] runs on the main thread.
 */
@SuppressLint("MissingPermission") // every call is behind permitted()
internal class BleSensors(
    private val context: Context,
) {
    private val log = logger("sensors")
    private val main = Handler(Looper.getMainLooper())
    private val adapter: BluetoothAdapter? =
        context
            .takeIf { it.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE) }
            ?.getSystemService(BluetoothManager::class.java)
            ?.adapter
    private val state = MutableStateFlow(SensorStatus(available = adapter != null))
    val status: StateFlow<SensorStatus> = state.asStateFlow()

    private val values = SensorLog()
    private val links = HashMap<String, BluetoothGatt>()
    private var chosen = emptyList<SensorDevice>()
    private var active = false
    private var searching: ScanCallback? = null

    /** What a search and a connection need; before Android 12 the position permission covers it. */
    val permissions: List<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            listOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }

    private fun permitted() =
        permissions.all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }

    /** [fix] with what the sensors said at its moment. Called from the thread the fixes arrive on. */
    fun stamp(fix: LocationFix): LocationFix = synchronized(values) { values.stamp(fix) }

    fun setChosen(devices: List<SensorDevice>) =
        main.post {
            chosen = devices
            state.update { it.copy(found = it.found.filterNot { f -> devices.any { d -> d.address == f.address } }) }
            sync()
        }

    fun setActive(on: Boolean) =
        main.post {
            if (active != on) {
                active = on
                sync()
            }
        }

    /** Brings the connections in line with what is chosen and whether a recording wants them. */
    @Suppress("DEPRECATION") // connectGatt without an executor: the only one down to Android 8
    private fun sync() {
        val wanted =
            if (active && permitted() &&
                adapter?.isEnabled == true
            ) {
                chosen.map { it.address }.toSet()
            } else {
                emptySet()
            }
        for (address in links.keys - wanted) {
            links.remove(address)?.let {
                it.disconnect()
                it.close()
            }
        }
        for (address in wanted - links.keys) {
            runCatching {
                val device = checkNotNull(adapter).getRemoteDevice(address)
                // autoConnect: the system connects whenever the sensor is in reach, for as long as it takes.
                device.connectGatt(context, true, Link(address), BluetoothDevice.TRANSPORT_LE)
            }.onSuccess { gatt -> gatt?.let { links[address] = it } }
                .onFailure { log.w(it) { "could not connect to a sensor" } }
        }
        if (wanted.isEmpty()) {
            synchronized(values) { values.clear() }
            state.update { it.copy(heartRate = null, cadence = null, powerW = null) }
        }
        publish(connected = emptySet(), keep = true)
    }

    /** [keep] leaves the sensors that are connected as they are; else exactly [connected] are. */
    private fun publish(
        connected: Set<String>,
        keep: Boolean,
    ) = state.update { status ->
        val before =
            status.chosen
                .filter { it.connected }
                .map { it.address }
                .toSet()
        val now = (if (keep) before else connected) intersect links.keys
        status.copy(chosen = chosen.map { it.copy(connected = it.address in now) })
    }

    private fun connected(
        address: String,
        on: Boolean,
    ) = main.post {
        val before =
            state.value.chosen
                .filter { it.connected }
                .map { it.address }
                .toSet()
        publish(if (on) before + address else before - address, keep = false)
        if (!on) state.update { it.copy(heartRate = null, cadence = null, powerW = null) }
    }

    /** Looks for sensors for a while. False when Bluetooth is off or may not be used. */
    fun search(): Boolean {
        val scanner = adapter?.takeIf { it.isEnabled && permitted() }?.bluetoothLeScanner ?: return false
        main.post {
            stopSearch()
            val callback =
                object : ScanCallback() {
                    override fun onScanResult(
                        callbackType: Int,
                        result: ScanResult,
                    ) = found(result)
                }
            val filters = SERVICES.map { ScanFilter.Builder().setServiceUuid(ParcelUuid(it)).build() }
            val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
            runCatching { scanner.startScan(filters, settings, callback) }
                .onSuccess {
                    searching = callback
                    state.update { it.copy(searching = true, found = emptyList()) }
                    main.postDelayed(endSearch, SEARCH_MS)
                }.onFailure { log.w(it) { "could not look for sensors" } }
        }
        return true
    }

    /** One object, so that the timer of an earlier search can be taken back. */
    private val endSearch = Runnable { stopSearch() }

    private fun stopSearch() {
        val callback = searching ?: return
        searching = null
        main.removeCallbacks(endSearch)
        runCatching { adapter?.bluetoothLeScanner?.stopScan(callback) }
        state.update { it.copy(searching = false) }
    }

    private fun found(result: ScanResult) {
        val address = result.device.address
        val name = result.scanRecord?.deviceName ?: runCatching { result.device.name }.getOrNull() ?: address
        main.post {
            state.update { status ->
                val known = chosen.any { it.address == address } || status.found.any { it.address == address }
                if (known) status else status.copy(found = status.found + SensorDevice(address, name))
            }
        }
    }

    private fun record(
        kind: SensorKind,
        value: Int,
    ) {
        synchronized(values) { values.add(kind, System.currentTimeMillis(), value) }
        state.update {
            when (kind) {
                SensorKind.HEART_RATE -> it.copy(heartRate = value)
                SensorKind.CADENCE -> it.copy(cadence = value)
                SensorKind.POWER -> it.copy(powerW = value)
            }
        }
    }

    /** One sensor: subscribes to what it offers, one characteristic after the other. */
    private inner class Link(
        private val address: String,
    ) : BluetoothGattCallback() {
        // One count per source: a power meter may send the crank in both measurements.
        private var cscCrank = CrankCadence()
        private var powerCrank = CrankCadence()
        private val pending = ArrayDeque<BluetoothGattCharacteristic>()

        override fun onConnectionStateChange(
            gatt: BluetoothGatt,
            status: Int,
            newState: Int,
        ) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                // The counts from before a gap say nothing about now.
                cscCrank = CrankCadence()
                powerCrank = CrankCadence()
                connected(address, true)
                gatt.discoverServices()
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                connected(address, false)
            }
        }

        override fun onServicesDiscovered(
            gatt: BluetoothGatt,
            status: Int,
        ) {
            pending.clear()
            for ((service, characteristic) in MEASUREMENTS) {
                gatt.getService(service)?.getCharacteristic(characteristic)?.let(pending::addLast)
            }
            subscribeNext(gatt)
        }

        override fun onDescriptorWrite(
            gatt: BluetoothGatt,
            descriptor: BluetoothGattDescriptor,
            status: Int,
        ) = subscribeNext(gatt)

        private fun subscribeNext(gatt: BluetoothGatt) {
            while (true) {
                val characteristic = pending.removeFirstOrNull() ?: return
                gatt.setCharacteristicNotification(characteristic, true)
                val descriptor = characteristic.getDescriptor(CLIENT_CONFIG) ?: continue
                if (write(gatt, descriptor)) return
            }
        }

        @Suppress("DEPRECATION") // the calls of before Android 13, which has no others
        private fun write(
            gatt: BluetoothGatt,
            descriptor: BluetoothGattDescriptor,
        ): Boolean =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                gatt.writeDescriptor(descriptor, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) ==
                    BluetoothStatusCodes.SUCCESS
            } else {
                descriptor.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                gatt.writeDescriptor(descriptor)
            }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
        ) = measured(characteristic.uuid, value)

        @Deprecated("Android 12 and older call this one")
        @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
        ) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                characteristic.value?.let { measured(characteristic.uuid, it) }
            }
        }

        private fun measured(
            characteristic: UUID,
            value: ByteArray,
        ) {
            when (characteristic) {
                HEART_RATE_MEASUREMENT -> {
                    parseHeartRate(value)?.let { record(SensorKind.HEART_RATE, it) }
                }

                RSC_MEASUREMENT -> {
                    parseRunningCadence(value)?.let { record(SensorKind.CADENCE, it) }
                }

                CSC_MEASUREMENT -> {
                    turned(parseCscCrank(value), cscCrank)
                }

                POWER_MEASUREMENT -> {
                    parsePower(value)?.let { record(SensorKind.POWER, it) }
                    turned(parsePowerCrank(value), powerCrank)
                }
            }
        }

        private fun turned(
            count: CrankCount?,
            crank: CrankCadence,
        ) {
            count?.let(crank::feed)?.let { record(SensorKind.CADENCE, it) }
        }
    }

    private companion object {
        const val SEARCH_MS = 15_000L

        fun short(id: Int): UUID = UUID.fromString("%08x-0000-1000-8000-00805f9b34fb".format(id))

        val HEART_RATE_MEASUREMENT = short(0x2A37)
        val RSC_MEASUREMENT = short(0x2A53)
        val CSC_MEASUREMENT = short(0x2A5B)
        val POWER_MEASUREMENT = short(0x2A63)
        val CLIENT_CONFIG = short(0x2902)

        /** Each service and its measurement: heart rate, running cadence, cycling cadence, cycling power. */
        val MEASUREMENTS =
            listOf(
                short(0x180D) to HEART_RATE_MEASUREMENT,
                short(0x1814) to RSC_MEASUREMENT,
                short(0x1816) to CSC_MEASUREMENT,
                short(0x1818) to POWER_MEASUREMENT,
            )
        val SERVICES = MEASUREMENTS.map { it.first }
    }
}
