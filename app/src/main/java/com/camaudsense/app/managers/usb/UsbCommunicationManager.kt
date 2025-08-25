package com.camaudsense.app.managers.usb

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbManager
import android.os.Build
import android.util.Log
import com.hoho.android.usbserial.driver.UsbSerialDriver
import com.hoho.android.usbserial.driver.UsbSerialPort
import com.hoho.android.usbserial.driver.UsbSerialProber
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import java.io.File
import java.nio.ByteBuffer

class UsbCommunicationManager(private val context: Context, private val onConnectionStateChanged: (Boolean) -> Unit) {
    private val usbManager = context.getSystemService(Context.USB_SERVICE) as UsbManager
    private var usbDevice: UsbDevice? = null
    private var connection: UsbDeviceConnection? = null
    private var serialPort: UsbSerialPort? = null
    private var usbSerialDriver: UsbSerialDriver? = null

    private val dataQueue = Channel<ByteArray>(Channel.UNLIMITED)
    private var sendingJob: Job? = null
    
    companion object {
        private const val TAG = "UsbCommunicationManager"
        private const val ACTION_USB_PERMISSION = "com.camaudsense.app.USB_PERMISSION"
        private const val BAUD_RATE = 115200
        private const val WRITE_TIMEOUT = 1000
        private const val READ_TIMEOUT = 1000

        // Protocol constants
        private const val FRAME_HEADER_CAMERA1: Byte = 0x01
        private const val FRAME_HEADER_CAMERA2: Byte = 0x02
        private const val FRAME_HEADER_AUDIO: Byte = 0x03
        private const val FRAME_END_MARKER: Byte = 0xFF.toByte()
    }
    
    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                ACTION_USB_PERMISSION -> {
                    synchronized(this) {
                        val device: UsbDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
                        } else {
                            @Suppress("DEPRECATION")
                            intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
                        }
                        if (intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)) {
                            device?.let {
                                Log.d(TAG, "USB permission granted for device: $it")
                                connectToDevice(it)
                            }
                        } else {
                            Log.d(TAG, "USB permission denied for device $device")
                            onConnectionStateChanged(false)
                        }
                    }
                }
                UsbManager.ACTION_USB_DEVICE_ATTACHED -> {
                    Log.d(TAG, "USB device attached")
                    val device: UsbDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
                    }
                    device?.let {
                        Log.d(TAG, "Requesting permission for attached device: $it")
                        requestPermission(it)
                    }
                }
                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    Log.d(TAG, "USB device detached")
                    disconnect()
                }
            }
        }
    }
    
    fun initialize() {
        Log.d(TAG, "Initializing USB Communication Manager")

        // Test USB host support first
        testUsbHostSupport()

        val filter = IntentFilter().apply {
            addAction(ACTION_USB_PERMISSION)
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }

        // Use version-appropriate receiver registration
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(usbReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            context.registerReceiver(usbReceiver, filter)
        }

        // Check for already connected devices
        checkForConnectedDevices()
    }
    
    private fun checkForConnectedDevices() {
        Log.d(TAG, "Checking for connected USB devices...")

        // First, check ALL USB devices connected to the system
        val allUsbDevices = usbManager.deviceList
        Log.d(TAG, "Total USB devices connected: ${allUsbDevices.size}")

        allUsbDevices.forEach { (deviceName, device) ->
            Log.d(TAG, "USB Device found: $deviceName")
            Log.d(TAG, "  VID: 0x${String.format("%04X", device.vendorId)} (${device.vendorId})")
            Log.d(TAG, "  PID: 0x${String.format("%04X", device.productId)} (${device.productId})")
            Log.d(TAG, "  Manufacturer: ${device.manufacturerName ?: "Unknown"}")
            Log.d(TAG, "  Product: ${device.productName ?: "Unknown"}")
            Log.d(TAG, "  Device Class: ${device.deviceClass}")
            Log.d(TAG, "  Interface Count: ${device.interfaceCount}")
            Log.d(TAG, "  Has Permission: ${usbManager.hasPermission(device)}")

            // Check interfaces
            for (i in 0 until device.interfaceCount) {
                val usbInterface = device.getInterface(i)
                Log.d(TAG, "    Interface $i: Class=${usbInterface.interfaceClass}, Subclass=${usbInterface.interfaceSubclass}")
            }
        }

        // Now check for USB Serial devices specifically
        val availableDrivers = UsbSerialProber.getDefaultProber().findAllDrivers(usbManager)
        Log.d(TAG, "USB Serial devices found by prober: ${availableDrivers.size}")

        if (availableDrivers.isEmpty()) {
            Log.d(TAG, "No USB serial devices found by UsbSerialProber")

            // If we have USB devices but no serial devices, try to find compatible ones manually
            if (allUsbDevices.isNotEmpty()) {
                Log.d(TAG, "Attempting to find compatible devices manually...")

                allUsbDevices.forEach { (deviceName, device) ->
                    // Check if this device might be compatible with common serial chips
                    val isCompatible = when {
                        // FTDI devices
                        device.vendorId == 0x0403 -> true
                        // CP210x devices
                        device.vendorId == 0x10C4 -> true
                        // PL2303 devices
                        device.vendorId == 0x067B -> true
                        // CH34x devices
                        device.vendorId == 0x1A86 -> true
                        // Arduino/generic CDC devices
                        device.vendorId == 0x2341 -> true
                        else -> false
                    }

                    if (isCompatible) {
                        Log.d(TAG, "Found potentially compatible device: $deviceName")
                        Log.d(TAG, "  This device should be supported by usb-serial-for-android")

                        if (!usbManager.hasPermission(device)) {
                            Log.d(TAG, "  Requesting permission for this device...")
                            requestPermission(device)
                            return // Exit early to handle one device at a time
                        }
                    }
                }
            }

            return
        }

        // If we found serial devices, proceed as normal
        val driver = availableDrivers[0]
        val device = driver.device

        Log.d(TAG, "Found USB Serial device: ${device.deviceName}, VID: 0x${String.format("%04X", device.vendorId)}, PID: 0x${String.format("%04X", device.productId)}")

        // Check if we already have permission
        if (usbManager.hasPermission(device)) {
            Log.d(TAG, "Already have permission for device, connecting...")
            connectToDevice(device)
        } else {
            Log.d(TAG, "Requesting permission for device...")
            requestPermission(device)
        }
    }
    
    private fun requestPermission(device: UsbDevice) {
        Log.d(TAG, "Requesting USB permission for device: ${device.deviceName}")
        val permissionIntent = PendingIntent.getBroadcast(
            context, 0, Intent(ACTION_USB_PERMISSION), 
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            } else {
                PendingIntent.FLAG_UPDATE_CURRENT
            }
        )
        usbManager.requestPermission(device, permissionIntent)
    }
    
    private fun connectToDevice(device: UsbDevice) {
        try {
            Log.d(TAG, "Attempting to connect to USB device: ${device.deviceName}")

            usbDevice = device

            // Find the driver for this specific device - following the example
            val driver = UsbSerialProber.getDefaultProber().probeDevice(device)
            
            if (driver == null) {
                Log.e(TAG, "No driver available for device: ${device.deviceName}")
                onConnectionStateChanged(false)
                return
            }
            
            usbSerialDriver = driver

            // Open connection to the device - following the example
            connection = usbManager.openDevice(device)
            if (connection == null) {
                Log.e(TAG, "Failed to open device connection - connection is null")
                onConnectionStateChanged(false)
                return
            }

            // Most devices have just one port (port 0) - following the example
            if (driver.ports.isEmpty()) {
                Log.e(TAG, "No ports available on the USB device")
                onConnectionStateChanged(false)
                return
            }
            
            serialPort = driver.ports[0]

            // Open the port with the connection - following the example
            serialPort?.open(connection!!)

            // Set parameters - following the example
            serialPort?.setParameters(
                BAUD_RATE,
                8, // data bits
                UsbSerialPort.STOPBITS_1,
                UsbSerialPort.PARITY_NONE
            )
            
            Log.d(TAG, "USB Serial device connected successfully")
            onConnectionStateChanged(true)
            startSendingData()
            
        } catch (e: Exception) {
            Log.e(TAG, "Error connecting to USB device: ${e.message}", e)
            onConnectionStateChanged(false)
            disconnect()
        }
    }
    
    private fun startSendingData() {
        sendingJob = CoroutineScope(Dispatchers.IO).launch {
            try {
                for (data in dataQueue) {
                    try {
                        // Use direct write as shown in the example
                        serialPort?.write(data, WRITE_TIMEOUT)
                        Log.v(TAG, "Sent ${data.size} bytes via USB")
                    } catch (e: Exception) {
                        Log.e(TAG, "Error sending data via USB: ${e.message}", e)
                        // If we can't send data, the connection might be broken
                        break
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error in sending data coroutine: ${e.message}", e)
            }
        }
    }
    
    fun sendCameraFrame(cameraIndex: Int, frameData: ByteArray) {
        if (isConnected()) {
            val header = if (cameraIndex == 0) FRAME_HEADER_CAMERA1 else FRAME_HEADER_CAMERA2
            val packet = createDataPacket(header, frameData)
            
            // Use trySend to avoid blocking
            if (!dataQueue.trySend(packet).isSuccess) {
                Log.w(TAG, "Failed to queue camera frame - queue might be full")
            }
        } else {
            Log.w(TAG, "Cannot send camera frame - USB not connected")
        }
    }

    fun sendAudioData(audioData: ByteArray) {
        if (isConnected()) {
            val packet = createDataPacket(FRAME_HEADER_AUDIO, audioData)
            
            // Use trySend to avoid blocking
            if (!dataQueue.trySend(packet).isSuccess) {
                Log.w(TAG, "Failed to queue audio data - queue might be full")
            }
        } else {
            Log.w(TAG, "Cannot send audio data - USB not connected")
        }
    }
    
    private fun createDataPacket(header: Byte, data: ByteArray): ByteArray {
        val timestamp = System.currentTimeMillis()
        val totalSize = 1 + 8 + 4 + data.size + 1 // header + timestamp + size + data + end marker
        
        return ByteBuffer.allocate(totalSize).apply {
            put(header)                    // Frame type
            putLong(timestamp)             // Timestamp
            putInt(data.size)              // Data size
            put(data)                      // Actual data
            put(FRAME_END_MARKER)          // End marker
        }.array()
    }
    
    fun disconnect() {
        Log.d(TAG, "Disconnecting USB device...")

        sendingJob?.cancel()
        sendingJob = null

        try {
            serialPort?.close()
            Log.d(TAG, "Serial port closed")
        } catch (e: Exception) {
            Log.e(TAG, "Error closing serial port: ${e.message}", e)
        }
        
        try {
            connection?.close()
            Log.d(TAG, "USB connection closed")
        } catch (e: Exception) {
            Log.e(TAG, "Error closing USB connection: ${e.message}", e)
        }

        onConnectionStateChanged(false)
        
        usbDevice = null
        connection = null
        serialPort = null
        usbSerialDriver = null

        Log.d(TAG, "USB disconnection complete")
    }
    
    fun cleanup() {
        Log.d(TAG, "Cleaning up USB Communication Manager")

        try {
            context.unregisterReceiver(usbReceiver)
        } catch (e: Exception) {
            Log.e(TAG, "Error unregistering USB receiver: ${e.message}", e)
        }
        disconnect()
    }
    
    fun isConnected(): Boolean {
        return serialPort?.isOpen == true
    }

    // Method to manually refresh device list - useful for debugging
    fun refreshDevices() {
        Log.d(TAG, "Manually refreshing USB devices...")
        checkForConnectedDevices()
    }

    // Method to test USB host functionality
    fun testUsbHostSupport() {
        Log.d(TAG, "Testing USB host support...")

        val packageManager = context.packageManager
        val hasUsbHost = packageManager.hasSystemFeature("android.hardware.usb.host")
        Log.d(TAG, "USB Host support available: $hasUsbHost")

        if (!hasUsbHost) {
            Log.e(TAG, "This device does not support USB host mode!")
            Log.e(TAG, "USB OTG functionality is required for USB serial communication")
        }

        // Check if USB debugging is enabled (might interfere)
        try {
            val isDebugEnabled = android.provider.Settings.Global.getInt(
                context.contentResolver,
                android.provider.Settings.Global.ADB_ENABLED,
                0
            ) == 1
            Log.d(TAG, "USB debugging enabled: $isDebugEnabled")
            if (isDebugEnabled) {
                Log.w(TAG, "USB debugging is enabled - this might prevent access to USB devices")
            }
        } catch (e: Exception) {
            Log.d(TAG, "Cannot check USB debugging status: ${e.message}")
        }

        // Force refresh devices
        checkForConnectedDevices()
    }
}
