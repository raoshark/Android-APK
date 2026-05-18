package com.example.BluetoothAndroidApplication

import android.app.Service
import android.bluetooth.*
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.Intent
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import android.widget.Toast
import androidx.annotation.RequiresPermission
import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import java.util.concurrent.TimeUnit
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.AdvertisingSet
import android.bluetooth.le.BluetoothLeAdvertiser
import java.io.IOException
import java.util.UUID
import android.bluetooth.le.AdvertiseData
import android.content.pm.PackageManager
import android.os.ParcelUuid
import androidx.core.app.ActivityCompat

/**
 * Activity to enable Bluetooth discoverable mode for a specified duration.
 * Requests the user to make the device discoverable to other Bluetooth devices.
 */

class DiscoverableActivity : Activity() {
    /**
     * Called when the activity is first created.
     * Starts an intent to request discoverable mode with duration of 300 seconds.
     */

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val discoverableIntent = Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE).apply {
            putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 300)
        }

        startActivityForResult(discoverableIntent, 1)
    }
    /**
     * Called when the discoverable intent finishes.
     * Simply finishes this activity.
     */

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        finish()
    }
}
/**
 * Service class responsible for managing Bluetooth Classic and BLE functionality.
 */
class BluetoothService : Service() {

    private lateinit var context: Context
    private var readRequestCount = 0
    private val bluetoothAdapter: BluetoothAdapter? = BluetoothAdapter.getDefaultAdapter()
    private val bluetoothLeScanner: BluetoothLeScanner? = bluetoothAdapter?.bluetoothLeScanner
    private var bluetoothGatt: BluetoothGatt? = null
    private val scanTimeout: Long = 30000
    private val handler = Handler(Looper.getMainLooper())
    private var receiveMethodName: String? = null
    private var bluetoothSocket: BluetoothSocket? = null
    private val discoveredDevices = mutableSetOf<String>()
    private var argValues: List<String>? = null

    private var receiveArguments: String? = null
    private var advertisingSet: AdvertisingSet? = null
    private var advertiser: BluetoothLeAdvertiser? = null
    private var isGattSetup = false
    /**
     * Initializes the service, registers receivers and Bluetooth profiles.
     */

    @RequiresApi(Build.VERSION_CODES.O)
    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    override fun onCreate() {
        super.onCreate()
        Log.d("onCreate", "inside on create method")
        context = this
        val channelId = "bluetooth_service_channel"
        createNotificationChannel(channelId)
        val notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle("Bluetooth Service")
            .setContentText("Service is running")
            .setSmallIcon(R.drawable.ic_notification)
            .setOngoing(true)
            .build()
        startForeground(1, notification)
        registerReceiver(deviceDiscoveryReceiver, IntentFilter(BluetoothDevice.ACTION_FOUND))
        registerReceiver(pairingReceiver, IntentFilter(BluetoothDevice.ACTION_PAIRING_REQUEST))
        Log.d("BluetoothService", "Service created and receivers registered.")
    }

    /**
     * Called when the service is explicitly started.
     */
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Log.d("BluetoothService", "Service started")
        val methodName = intent?.getStringExtra("methodName")
        val arguments = intent?.getStringExtra("arguments")
        if (methodName != null) {
            handleReceivedArguments(methodName, arguments)
        }
        return START_STICKY
    }

    /**
     * Cleans up resources when service is destroyed.
     */
    override fun onDestroy() {
        super.onDestroy()
        unregisterReceiver(deviceDiscoveryReceiver)
        try {
        } catch (e: Exception) {
            Log.w("BluetoothService", "SCO receiver already unregistered: ${e.message}")
        }
        Log.d("BluetoothService", "Service destroyed and receivers unregistered")
    }

    override fun onBind(intent: Intent?): IBinder? {
        return null
    }
    private fun createNotificationChannel(channelId: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "Bluetooth Audio Service",
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }


    /**
     * BroadcastReceiver to listen for discovered Bluetooth Classic devices.
     */
    private val deviceDiscoveryReceiver = object : BroadcastReceiver() {
        @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
        override fun onReceive(context: Context, intent: Intent) {
            if (intent?.action == BluetoothDevice.ACTION_FOUND) {
                val device: BluetoothDevice? =
                    intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                val deviceName = device?.name ?: "Unknown Device"
                val deviceAddress = device?.address ?: "Unknown address"
                Log.d("BluetoothScan", "Found Device : $deviceName - $deviceAddress")
                if (deviceAddress.isNotEmpty()) {
                    discoveredDevices.add(deviceAddress)
                }

            }
        }
    }

    /**
     * Parses arguments and invokes the appropriate method using reflection.
     */
    fun handleReceivedArguments(methodName: String?, arguments: String?) {
        try {
            if (arguments != null) {
                argValues = arguments.split('-').map { it.trim() }.filter { it.isNotEmpty() }
            }
            val methodNameToCall = methodName ?: receiveMethodName
            val method = methodNameToCall?.let {
                this::class.java.getDeclaredMethod(it)
            }
            method?.isAccessible = true
            method?.invoke(this)
        } catch (e: Exception) {
            Log.e("MethodInvoke", "Error invoking method", e)
        }
    }

    /**
     * Turns on Bluetooth if it is supported and not already enabled.
     * Requires BLUETOOTH_CONNECT permission.
     */
    @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
    fun turnOnBluetooth() {
        if (bluetoothAdapter == null) {
            Toast.makeText(context, "Bluetooth not supported", Toast.LENGTH_SHORT).show()
            return
        }
        if (!bluetoothAdapter.isEnabled) {
            bluetoothAdapter.enable()
            Toast.makeText(context, "Turning Bluetooth ON.", Toast.LENGTH_SHORT).show()
            Log.d("turnOnBluetooth", "bluetooth turned on")
        } else {
            Toast.makeText(context, "Bluetooth is already ON", Toast.LENGTH_SHORT).show()
        }
    }

    /**
     * Turns off Bluetooth if it is supported and currently enabled.
     * Requires BLUETOOTH_CONNECT permission.
     */
    @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
    fun turnOffBluetooth() {
        if (bluetoothAdapter == null) {
            Toast.makeText(context, "Bluetooth not supported", Toast.LENGTH_SHORT).show()
            Log.d("turnOffBluetooth", "bluetooth turned off")
            return
        }
        if (bluetoothAdapter.isEnabled) {
            bluetoothAdapter.disable()
            Toast.makeText(context, "Turning Bluetooth OFF", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(context, "Bluetooth is already OFF", Toast.LENGTH_SHORT).show()
        }
    }

    /**
     * Starts classic Bluetooth device discovery (scanning).
     * Requires BLUETOOTH_SCAN permission.
     */
    @RequiresPermission(Manifest.permission.BLUETOOTH_SCAN)
    fun scanDevices() {
        discoveredDevices.clear()
        if (bluetoothAdapter == null) {
            Toast.makeText(context, "Bluetooth not supported", Toast.LENGTH_SHORT).show()
            Log.d("BluetoothScan", "Bluetooth not supported on this device.")
            return
        }
        if (!bluetoothAdapter.isEnabled) {
            Toast.makeText(context, "Bluetooth is OFF. Turn it ON first.", Toast.LENGTH_SHORT)
                .show()
            Log.d("BluetoothScan", "Bluetooth is OFF.")
            return
        }
        val started = bluetoothAdapter.startDiscovery()
        Log.d("scanDevices", "started is : $started")
        if (started) {
            Toast.makeText(context, "Started scanning...", Toast.LENGTH_SHORT).show()
            Log.d("BluetoothScan", "Bluetooth scanning started")
        } else {
            Toast.makeText(context, "Failed to start scanning", Toast.LENGTH_SHORT).show()
            Log.d("BluetoothScan", "Failed to start scanning.")
        }
    }

    /**
     * Stops classic Bluetooth device discovery.
     * Unregisters the BroadcastReceiver used for device discovery.
     * Requires BLUETOOTH_SCAN permission.
     */
    @RequiresPermission(Manifest.permission.BLUETOOTH_SCAN)
    fun stopScan() {
        bluetoothAdapter?.cancelDiscovery()
        Toast.makeText(context, "Scanning stopped", Toast.LENGTH_SHORT).show()
        Log.d("BluetoothScan", "Bluetooth scanning stopped")
    }

    /**
     * Initiates pairing (bonding) with a Bluetooth device.
     * Requires BLUETOOTH_CONNECT permission.
     *
     * @param macAddress MAC address of the device to pair with.
     */
    @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
    fun pairDevice() {
        val macAddress = argValues?.getOrNull(0)
        if (macAddress == null) {
            Log.e("connectToBLEDevice", "MAC address is null")
            Toast.makeText(context, "MAC address is missing.", Toast.LENGTH_SHORT).show()
            return
        }
        val device = bluetoothAdapter?.getRemoteDevice(macAddress)
        if (device == null) {
            Toast.makeText(context, "Device not found", Toast.LENGTH_SHORT).show()
            Log.d("BluetoothConnect", "Device not found for address: $macAddress")
            return
        }
        if (device.bondState == BluetoothDevice.BOND_NONE) {
            try {
                val dev = device.createBond()
                Toast.makeText(context, "paired to ${device.name} result : $dev", Toast.LENGTH_LONG)
                    .show()
                Log.d("pairDevice", "paired to : ${device.name} result : $dev")
            } catch (e: Exception) {
                Toast.makeText(context, "pairing failed: ${e.message}", Toast.LENGTH_SHORT).show()
                Log.d("pairDevice", "pairing failed :${e.message}")
            }
        } else {
            Toast.makeText(context, "${device.name} already paired ", Toast.LENGTH_LONG).show()
            Log.d("pairDevice", "${device.name} already paired")
        }
        TimeUnit.SECONDS.sleep(5)
    }

    @RequiresPermission(allOf = [
        Manifest.permission.BLUETOOTH_CONNECT,
        Manifest.permission.BLUETOOTH_SCAN
    ])
    fun connect() {
        val macAddress = argValues?.getOrNull(0)
        if (macAddress == null) {
            Log.e("connectToDevice", "MAC address is null")
            Toast.makeText(context, "MAC address is missing.", Toast.LENGTH_SHORT).show()
            return
        }
        val device = bluetoothAdapter?.getRemoteDevice(macAddress)
        if (device == null) {
            Log.d("connectToDevice", "Device not found for address: $macAddress")
            Toast.makeText(context, "Device not found", Toast.LENGTH_SHORT).show()
            return
        }
        Thread {
            try {
                val uuid = device.uuids?.firstOrNull()?.uuid
                    ?: UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
                bluetoothAdapter?.cancelDiscovery()
                bluetoothSocket =
                    device.createRfcommSocketToServiceRecord(uuid)
                bluetoothSocket?.connect()
                Log.d("connectToDevice",
                    "Connected to device: ${device.name} at $macAddress")
                handler.post {
                    onConnected(true)
                }
            } catch (e: IOException) {
                Log.e("connectToDevice", "Connection failed: ${e.message}")
                handler.post {
                    onConnected(false)
                }
            }
        }.start()
    }

    fun onConnected(success: Boolean) {
        if (success) {
            Toast.makeText(context, "Connection successful!", Toast.LENGTH_SHORT).show()
            Log.d("connectToDevice", "Connection successful.")
        } else {
            Toast.makeText(context, "Connection failed.", Toast.LENGTH_SHORT).show()
            Log.d("connectToDevice", "Connection failed.")
        }
    }

    /**
     * Starts BLE scanning for nearby BLE devices.
     * Automatically stops scanning after a timeout.
     * Requires BLUETOOTH_SCAN permission.
     */
    @RequiresPermission(Manifest.permission.BLUETOOTH_SCAN)
    fun startBLEScan() {
        if (bluetoothAdapter == null || !bluetoothAdapter.isEnabled) {
            Log.d("BLEScan", "Bluetooth not enabled")
            Toast.makeText(context, "Bluetooth OFF", Toast.LENGTH_SHORT).show()
            return
        }
        val scanner = bluetoothAdapter.bluetoothLeScanner
        if (scanner == null) {
            Log.d("BLEScan", "BLE scanner not available")
            return
        }
        Log.d("BLEScan", "Starting BLE scan")
        scanner.startScan(scanCallback)
        handler.postDelayed({
            scanner.stopScan(scanCallback)
            Log.d("BLEScan", "BLE scan stopped")
        }, 10000)
    }

    /**
     * Callback for BLE scan results.
     */
    private val scanCallback = object : ScanCallback() {
        @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val device = result.device
            val name = device.name ?: "Unknown"
            val address = device.address
            Log.d("BLEScan", "Device Found: $name - $address")
            handler.post {
                Toast.makeText(context,
                    "BLE Device: $name",
                    Toast.LENGTH_SHORT).show()
            }
        }
        override fun onScanFailed(errorCode: Int) {
            Log.e("BLEScan", "Scan failed: $errorCode")
        }
    }

    /**
     * Connects to a BLE device using GATT.
     * Requires BLUETOOTH_CONNECT and BLUETOOTH_SCAN permissions.
     *
     * @param macAddress MAC address of the BLE device to connect.
     */
    @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
    fun leConnect() {
        val macAddress = argValues?.getOrNull(0)
        if (macAddress == null) {
            Log.e("BLEConnect", "MAC address missing")
            return
        }
        val device = bluetoothAdapter?.getRemoteDevice(macAddress)
        if (device == null) {
            Log.e("BLEConnect", "Device not found")
            return
        }
        Log.d("BLEConnect", "Connecting to $macAddress")
        bluetoothGatt =
            device.connectGatt(context, true, gattCallback)
    }

    /**
     * GATT callback for BLE connection events and service discovery.
     */
    private val gattCallback = object : BluetoothGattCallback() {
        @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
        @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
        override fun onConnectionStateChange(
            gatt: BluetoothGatt,
            status: Int,
            newState: Int
        ) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                Log.d("PTS", "Connected to BLE device")
                handler.postDelayed({

                    gatt.discoverServices()

                }, 3000)
            }
        }

        /**
         * Called when BLE services are discovered on the device.
         * Logs discovered services and characteristics.
         */
        override fun onServicesDiscovered(
            gatt: BluetoothGatt,
            status: Int
        ) {

            Log.d("BLEConnect", "Services discovered")

            val service = gatt.getService(
                UUID.fromString(
                    "0000180F-0000-1000-8000-00805F9B34FB"
                )
            )

            val characteristic = service?.getCharacteristic(
                UUID.fromString(
                    "00002A19-0000-1000-8000-00805F9B34FB"
                )
            )

            if (characteristic != null) {

                Log.d(
                    "BLEConnect",
                    "Triggering encrypted read"
                )

                gatt.readCharacteristic(characteristic)
            }
        }
        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
            status: Int
        ) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                Log.d("PTS", "Read success: ${value.joinToString()}")
            } else {
                Log.e("PTS", "Read failed: $status")
            }
        }
    }
    private var writeRequestCount = 0

    private var gattServer: BluetoothGattServer? = null
    private val gattServerCallback = object : BluetoothGattServerCallback() {
        @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
        override fun onCharacteristicReadRequest(
            device: BluetoothDevice,
            requestId: Int,
            offset: Int,
            characteristic: BluetoothGattCharacteristic
        ) {
            readRequestCount++
            Log.d("PTS", "Read request received. Count: $readRequestCount, Bond: ${device.bondState}")
            if (readRequestCount == 1) {
                Log.d("PTS", "First read - SUCCESS")
                gattServer?.sendResponse(
                    device,
                    requestId,
                    BluetoothGatt.GATT_SUCCESS,
                    offset,
                    byteArrayOf(50)
                )
            } else {
                Log.d("PTS", "Second read -INSUFFICIENT AUTHENTICATION")
                gattServer?.sendResponse(
                    device,
                    requestId,
                    BluetoothGatt.GATT_INSUFFICIENT_AUTHENTICATION,
                    offset,
                    null
                )
            }
        }


        @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
        override fun onCharacteristicWriteRequest(
            device: BluetoothDevice,
            requestId: Int,
            characteristic: BluetoothGattCharacteristic,
            preparedWrite: Boolean,
            responseNeeded: Boolean,
            offset: Int,
            value: ByteArray
        ) {

            writeRequestCount++

            Log.d(
                "PTS",
                "Write request received. Count: $writeRequestCount, Bond: ${device.bondState}"
            )

            if (writeRequestCount == 1) {

                Log.d("PTS", "First write - SUCCESS")

                if (responseNeeded) {
                    gattServer?.sendResponse(
                        device,
                        requestId,
                        BluetoothGatt.GATT_SUCCESS,
                        offset,
                        byteArrayOf(50)
                    )
                }

            } else {

                Log.d("PTS", "Second write - INSUFFICIENT_AUTHENTICATION")

                if (responseNeeded) {
                    gattServer?.sendResponse(
                        device,
                        requestId,
                        BluetoothGatt.GATT_INSUFFICIENT_AUTHENTICATION,
                        offset,
                        null
                    )
                }
            }
        }
    }

    /**
     * Disconnects the current BLE GATT connection if one exists.
     */
    @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
    fun disconnect() {
        if (bluetoothGatt == null) {
            Log.d("Disconnect", "No  device connected")
            handler.post {
                Toast.makeText(context,
                    "No device connected",
                    Toast.LENGTH_SHORT).show()
            }
            return
        }
        try {
            bluetoothGatt?.disconnect()
            bluetoothGatt?.close()
            bluetoothGatt = null

            bluetoothSocket?.close()
            bluetoothSocket = null
            Log.d("Disconnect", "device disconnected")
            handler.post {
                onDisconnected(true)
            }
        } catch (e: Exception) {
            Log.e("Disconnect", "Disconnection failed: ${e.message}")
            handler.post {
                onDisconnected(false)
            }
        }
    }

    fun onDisconnected(success: Boolean) {
        if (success) {
            Toast.makeText(context,
                "BLE Disconnected",
                Toast.LENGTH_SHORT).show()
            Log.d("BLEDisconnect", "Disconnection successful")
        } else {
            Toast.makeText(context,
                "Disconnection failed",
                Toast.LENGTH_SHORT).show()
            Log.d("BLEDisconnect", "Disconnection failed")
        }
    }

    /**
     * Removes pairing (bond) from a Bluetooth device.
     * Requires BLUETOOTH_CONNECT permission.
     *
     * @param macAddress MAC address of the device to unpair.
     */
    @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
    fun unpairDevice() {
        val macAddress = argValues?.getOrNull(0)
        if (macAddress == null) {
            Log.e("unpairDevice", "MAC address is null")
            Toast.makeText(context, "MAC address missing", Toast.LENGTH_SHORT).show()
            return
        }
        val device = bluetoothAdapter?.getRemoteDevice(macAddress)
        if (device == null) {
            Log.e("unpairDevice", "Device not found")
            Toast.makeText(context, "Device not found", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val method = device.javaClass.getMethod("removeBond")
            val result = method.invoke(device) as Boolean
            Log.d("unpairDevice", "Unpair result: $result")
            handler.post {
                onUnpaired(result)
            }
        } catch (e: Exception) {
            Log.e("unpairDevice", "Unpair failed: ${e.message}")
            handler.post {
                onUnpaired(false)
            }
        }
    }
    fun onUnpaired(success: Boolean) {
        if (success) {
            Toast.makeText(context,
                "Device successfully unpaired",
                Toast.LENGTH_SHORT).show()

            Log.d("unpairDevice", "Device successfully unpaired")
        } else {
            Toast.makeText(context,
                "Unpairing failed",
                Toast.LENGTH_SHORT).show()
            Log.d("unpairDevice", "Unpairing failed")
        }
    }
    private val pairingReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == BluetoothDevice.ACTION_PAIRING_REQUEST) {
                val device: BluetoothDevice? =
                    intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                Log.d("PairingReceiver", "Pairing request from: ${device?.address}")
                try {
                    val method = device?.javaClass?.getMethod(
                        "setPairingConfirmation",
                        Boolean::class.javaPrimitiveType
                    )
                    Log.d("PairingReceiver", "Pairing request received - NOT confirming")
                } catch (e: Exception) {
                    Log.e("PairingReceiver", "Pairing confirmation failed: ${e.message}")
                }
            }
        }
    }
    private val advertiseCallback = object : AdvertiseCallback() {
        override fun onStartSuccess(settingsInEffect: AdvertiseSettings) {
            Log.d("BLEAdvertise", "Advertising started successfully")
            handler.post {
                Toast.makeText(context,
                    "BLE Advertising Started",
                    Toast.LENGTH_SHORT).show()
            }
        }

        override fun onStartFailure(errorCode: Int) {
            Log.e("BLEAdvertise", "Advertising failed: $errorCode")
            handler.post {
                Toast.makeText(context,
                    "Advertising failed: $errorCode",
                    Toast.LENGTH_SHORT).show()
            }
        }
    }
    @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
    fun setupGattServer() {
        val bluetoothManager = getSystemService(BluetoothManager::class.java)
        gattServer = bluetoothManager.openGattServer(this, gattServerCallback)
        val serviceUuid = UUID.fromString("0000180F-0000-1000-8000-00805F9B34FB")
        val service = BluetoothGattService(
            serviceUuid,
            BluetoothGattService.SERVICE_TYPE_PRIMARY
        )
        val charUuid = UUID.fromString("00002A19-0000-1000-8000-00805F9B34FB")
        val characteristic = BluetoothGattCharacteristic(
            charUuid,
            BluetoothGattCharacteristic.PROPERTY_READ,
            BluetoothGattCharacteristic.PERMISSION_READ_ENCRYPTED_MITM
        )
        characteristic.value = byteArrayOf(50)
        service.addCharacteristic(characteristic)
        // WRITE characteristic
        val writeCharUuid =
            UUID.fromString("00002A1A-0000-1000-8000-00805F9B34FB")

        val writeCharacteristic = BluetoothGattCharacteristic(
            writeCharUuid,
            BluetoothGattCharacteristic.PROPERTY_WRITE,
            BluetoothGattCharacteristic.PERMISSION_WRITE_ENCRYPTED_MITM
        )

        service.addCharacteristic(writeCharacteristic)

        val result = gattServer?.addService(service)
        Log.d("PTS", "Service added: $result")
    }

    /**
     * Starts BLE advertising to broadcast BLE services and device name.
     * Automatically stops advertising after a timeout.
     *
     * Requires BLUETOOTH_ADVERTISE permission.
     */
    @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
    fun startAdvertising() {

        if (!isGattSetup) {
            setupGattServer()
            isGattSetup = true
        }

        val adapter = bluetoothAdapter ?: return
        adapter.setName("PTS-GAP-06B8")

        advertiser = adapter.bluetoothLeAdvertiser ?: return

        if (
            ActivityCompat.checkSelfPermission(
                this,
                Manifest.permission.BLUETOOTH_ADVERTISE
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        advertiser?.stopAdvertising(advertiseCallback)

        // Default connectable = true
        val connectable =
            argValues?.getOrNull(0)?.toBooleanStrictOrNull() ?: true

        Log.d("BLEAdvertise", "Connectable flag: $connectable")

        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM)
            .setConnectable(connectable)
            .setTimeout(0)
            .build()

        val manufacturerId = 0x004C
        val manufacturerData = byteArrayOf(0x01, 0x02)

        val dataWithManufacturer = AdvertiseData.Builder()
            .setIncludeDeviceName(true)
            .setIncludeTxPowerLevel(true)
            .addServiceUuid(
                ParcelUuid(
                    UUID.fromString(
                        "0000180F-0000-1000-8000-00805F9B34FB"
                    )
                )
            )
            .addManufacturerData(
                manufacturerId,
                manufacturerData
            )
            .build()

        advertiser?.startAdvertising(
            settings,
            dataWithManufacturer,
            advertiseCallback
        )
    }

    /**
     * Stops BLE advertising if it was started.
     *
     * Requires BLUETOOTH_ADVERTISE permission.
     */
    @RequiresPermission(Manifest.permission.BLUETOOTH_ADVERTISE)
    fun stopAdvertising() {
        advertiser?.stopAdvertising(advertiseCallback)
        advertiser = null
        Log.d("BLEAdvertise", "BLE Advertising Stopped")
        handler.post {
            Toast.makeText(
                context,
                "BLE Advertising Stopped",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    /**
     * Performs a GATT characteristic read on a connected BLE device.
     * Requires:
     * - Active BLE connection
     * - BLUETOOTH_CONNECT permission
     */
    @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
    fun gattRead() {
        if (bluetoothGatt == null) {
            Log.e("PTS", "Gatt not connected")
            return
        }
        val targetCharUUID = UUID.fromString("00004509-0000-1000-8000-00805f9b34fb")
        for (service in bluetoothGatt!!.services) {
            for (characteristic in service.characteristics) {
                if (characteristic.uuid == targetCharUUID) {
                    Log.d("PTS", "Found characteristic in service: ${service.uuid}")
                    val result = bluetoothGatt!!.readCharacteristic(characteristic)
                    Log.d("PTS", "Read request sent: $result")
                    return
                }
            }
        }
        Log.e("PTS", "Characteristic not found!")
    }

    @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
    fun gattWrite() {
        if (bluetoothGatt == null) {
            Log.e("PTS", "Gatt not connected")
            return
        }
        val targetCharUUID = UUID.fromString("00004509-0000-1000-8000-00805f9b34fb")
        for (service in bluetoothGatt!!.services) {
            for (characteristic in service.characteristics) {
                if (characteristic.uuid == targetCharUUID) {
                    Log.d("PTS", "Found characteristic in service: ${service.uuid}")
                    val result = bluetoothGatt!!.writeCharacteristic(characteristic)
                    Log.d("PTS", "write request sent: $result")
                    return
                }
            }
        }
        Log.e("PTS", "Characteristic not found!")
    }

    @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
    fun cleanupGattServer(){
        gattServer?.close()
        gattServer = null
        isGattSetup = false
        Log.d("GATTServer","Gatt Server cleaned.")
    }

}