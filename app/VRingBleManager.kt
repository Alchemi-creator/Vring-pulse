package com.vringpulse.app

import android.annotation.SuppressLint
import android.bluetooth.*
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import java.util.UUID

/**
 * Native Android BLE GATT manager for VRing / Da Rings (Moyoung CRREPA protocol).
 * Service:  0000FDDA-0000-1000-8000-00805F9B34FB
 * Notify:   0000FDD1-0000-1000-8000-00805F9B34FB (telemetry frames)
 * Write:    0000FDD2-0000-1000-8000-00805F9B34FB (commands)
 * Gesture:  0000FDD3-0000-1000-8000-00805F9B34FB (shake/shutter type=3/0x17)
 */
@SuppressLint("MissingPermission")
class VRingBleManager(
    private val context: Context,
    private val listener: Listener
) {
    interface Listener {
        fun onConnectionStateChanged(connected: Boolean, deviceName: String?)
        fun onPacket(source: String, hex: String, hr: Int, spo2: Int, hrv: Int, isGesture: Boolean)
        fun onStatusMessage(message: String, tone: String)
    }

    companion object {
        val SERVICE_FDDA: UUID = UUID.fromString("0000fdda-0000-1000-8000-00805f9b34fb")
        val SERVICE_FDD0: UUID = UUID.fromString("0000fdd0-0000-1000-8000-00805f9b34fb")
        val CHAR_NOTIFY_FDD1: UUID = UUID.fromString("0000fdd1-0000-1000-8000-00805f9b34fb")
        val CHAR_WRITE_FDD2: UUID = UUID.fromString("0000fdd2-0000-1000-8000-00805f9b34fb")
        val CHAR_GESTURE_FDD3: UUID = UUID.fromString("0000fdd3-0000-1000-8000-00805f9b34fb")
        val CCCD_DESCRIPTOR: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val bluetoothManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
    private val adapter: BluetoothAdapter? get() = bluetoothManager.adapter

    private var gatt: BluetoothGatt? = null
    private var writeChar: BluetoothGattCharacteristic? = null
    private var isScanning = false
    private var connectedName: String? = null

    private val keepAliveRunnable = object : Runnable {
        override fun run() {
            if (gatt != null && writeChar != null) {
                sendCommand("KEEPALIVE")
            }
            mainHandler.postDelayed(this, 30_000L) // 30s keep-alive prevents ~90s idle drop
        }
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val device = result.device ?: return
            stopScan()
            listener.onStatusMessage("Found ${device.name ?: "VRing"} — connecting…", "teal")
            connectDevice(device)
        }

        override fun onScanFailed(errorCode: Int) {
            isScanning = false
            listener.onStatusMessage("BLE scan failed (code $errorCode)", "amber")
        }
    }

    fun startScanAndConnect() {
        val btAdapter = adapter
        if (btAdapter == null || !btAdapter.isEnabled) {
            listener.onStatusMessage("Please turn on Bluetooth first.", "amber")
            return
        }
        val scanner = btAdapter.bluetoothLeScanner
        if (scanner == null) {
            listener.onStatusMessage("BLE scanner unavailable on this device.", "amber")
            return
        }
        if (isScanning) stopScan()
        isScanning = true
        listener.onStatusMessage("Scanning for VRing (0xFDDA)…", "teal")

        val filters = listOf(
            ScanFilter.Builder().setServiceUuid(ParcelUuid(SERVICE_FDDA)).build(),
            ScanFilter.Builder().setServiceUuid(ParcelUuid(SERVICE_FDD0)).build()
        )
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()

        scanner.startScan(filters, settings, scanCallback)

        // Stop scan after 12s timeout if no ring found
        mainHandler.postDelayed({
            if (isScanning) {
                stopScan()
                listener.onStatusMessage("No VRing found nearby — simulator active.", "amber")
            }
        }, 12_000L)
    }

    private fun stopScan() {
        if (!isScanning) return
        isScanning = false
        adapter?.bluetoothLeScanner?.stopScan(scanCallback)
    }

    private fun connectDevice(device: BluetoothDevice) {
        gatt?.close()
        connectedName = device.name ?: "VRing"
        gatt = device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
    }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                mainHandler.post { listener.onConnectionStateChanged(true, connectedName) }
                gatt.discoverServices()
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                writeChar = null
                mainHandler.removeCallbacks(keepAliveRunnable)
                mainHandler.post { listener.onConnectionStateChanged(false, null) }
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) return
            val service = gatt.getService(SERVICE_FDDA) ?: return
            writeChar = service.getCharacteristic(CHAR_WRITE_FDD2)

            service.getCharacteristic(CHAR_NOTIFY_FDD1)?.let { enableNotify(gatt, it) }
            mainHandler.postDelayed({
                service.getCharacteristic(CHAR_GESTURE_FDD3)?.let { enableNotify(gatt, it) }
            }, 300L)

            mainHandler.removeCallbacks(keepAliveRunnable)
            mainHandler.postDelayed(keepAliveRunnable, 30_000L)
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray
        ) {
            handleBytes(characteristic.uuid, value)
        }

        @Deprecated("Legacy callback for Android < 13")
        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic
        ) {
            val value = characteristic.value ?: return
            handleBytes(characteristic.uuid, value)
        }
    }

    private fun enableNotify(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
        gatt.setCharacteristicNotification(characteristic, true)
        val desc = characteristic.getDescriptor(CCCD_DESCRIPTOR) ?: return
        desc.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        gatt.writeDescriptor(desc)
    }

    private fun handleBytes(uuid: UUID, bytes: ByteArray) {
        val hex = bytes.joinToString(" ") { "%02X".format(it) }
        val isGesture = uuid == CHAR_GESTURE_FDD3 &&
            bytes.size >= 6 && (bytes[4].toInt() and 0xFF) == 0x03 && (bytes[5].toInt() and 0xFF) == 0x17

        var hr = 0
        var spo2 = 0
        var hrv = 0
        // Decode Moyoung frame: FD DA 10 <len> <type> <feature> <payload...>
        if (bytes.size >= 7 && (bytes[0].toInt() and 0xFF) == 0xFD && (bytes[1].toInt() and 0xFF) == 0xDA) {
            val type = bytes[4].toInt() and 0xFF
            val feat = bytes[5].toInt() and 0xFF
            when {
                type == 0x01 && feat == 0x09 -> hr = bytes[6].toInt() and 0xFF
                type == 0x02 && feat == 0x0B -> spo2 = bytes[6].toInt() and 0xFF
                type == 0x02 && feat == 0x10 -> hrv = bytes[6].toInt() and 0xFF
            }
        }
        val source = if (uuid == CHAR_GESTURE_FDD3) "FDD3" else "FDD1"
        mainHandler.post { listener.onPacket(source, hex, hr, spo2, hrv, isGesture) }
    }

    fun sendCommand(cmd: String) {
        val payload = when (cmd) {
            "HR" -> byteArrayOf(0xFD.toByte(), 0xDA.toByte(), 0x10, 0x03, 0x01, 0x09, 0x01)
            "SPO2" -> byteArrayOf(0xFD.toByte(), 0xDA.toByte(), 0x10, 0x03, 0x02, 0x0B, 0x01)
            "HRV" -> byteArrayOf(0xFD.toByte(), 0xDA.toByte(), 0x10, 0x02, 0x02, 0x10)
            "TEMP" -> byteArrayOf(0xFD.toByte(), 0xDA.toByte(), 0x10, 0x02, 0x02, 0x16)
            "STRESS" -> byteArrayOf(0xFD.toByte(), 0xDA.toByte(), 0x10, 0x02, 0x02, 0x19)
            "SLEEP" -> byteArrayOf(0xFD.toByte(), 0xDA.toByte(), 0x10, 0x02, 0x02, 0x0E)
            "SHUTTER" -> byteArrayOf(0xFD.toByte(), 0xDA.toByte(), 0x10, 0x03, 0x01, 0x21, 0x01)
            "KEEPALIVE" -> byteArrayOf(0xFD.toByte(), 0xDA.toByte(), 0x10, 0x04, 0x01, 0x30, 0x00, 0x00)
            else -> return
        }
        val targetGatt = gatt ?: return
        val targetChar = writeChar ?: return
        targetChar.writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        targetChar.value = payload
        targetGatt.writeCharacteristic(targetChar)
    }

    fun release() {
        stopScan()
        mainHandler.removeCallbacks(keepAliveRunnable)
        gatt?.close()
        gatt = null
    }
}
