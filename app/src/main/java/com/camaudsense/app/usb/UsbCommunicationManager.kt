package com.camaudsense.app.usb

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbManager
import android.util.Log
import com.hoho.android.usbserial.driver.UsbSerialPort
import com.hoho.android.usbserial.driver.UsbSerialProber
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import java.nio.ByteBuffer

class UsbCommunicationManager(private val context: Context) {
    private val usbManager = context.getSystemService(Context.USB_SERVICE) as UsbManager
    private var usbDevice: UsbDevice? = null
    private var connection: UsbDeviceConnection? = null
    private var serialPort: UsbSerialPort? = null
    
    private val dataQueue = Channel<ByteArray>(Channel.UNLIMITED)
    private var sendingJob: Job? = null
    
    companion object {
        private const val TAG = "UsbCommunicationManager"
        private const val ACTION_USB_PERMISSION = "com.camaudsense.app.USB_PERMISSION"
        private const val BAUD_RATE = 115200
        private const val WRITE_TIMEOUT = 1000
        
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
                        val device: UsbDevice? = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                            intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
                        } else {
                            @Suppress("DEPRECATION")
                            intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
                        }
                        if (intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)) {
                            device?.let { connectToDevice(it) }
                        } else {
                            Log.d(TAG, "Permission denied for device $device")
                        }
                    }
                }
                UsbManager.ACTION_USB_DEVICE_ATTACHED -> {
                    val device: UsbDevice? = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                        intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
                    }
                    device?.let { requestPermission(it) }
                }
                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    Log.d(TAG, "USB device detached")
                    disconnect()
                }
            }
        }
    }
    
    fun initialize() {
        val filter = IntentFilter().apply {
            addAction(ACTION_USB_PERMISSION)
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }

        // Use version-appropriate receiver registration
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            // Android 13+ requires the exported flag for custom broadcasts
            context.registerReceiver(usbReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            // For older Android versions, use the legacy method
            @Suppress("UnspecifiedRegisterReceiverFlag")
            context.registerReceiver(usbReceiver, filter)
        }

        // Check for already connected devices
        checkForConnectedDevices()
    }
    
    private fun checkForConnectedDevices() {
        val availableDrivers = UsbSerialProber.getDefaultProber().findAllDrivers(usbManager)
        if (availableDrivers.isNotEmpty()) {
            val driver = availableDrivers[0]
            requestPermission(driver.device)
        }
    }
    
    private fun requestPermission(device: UsbDevice) {
        val permissionIntent = PendingIntent.getBroadcast(
            context, 0, Intent(ACTION_USB_PERMISSION), 
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        usbManager.requestPermission(device, permissionIntent)
    }
    
    private fun connectToDevice(device: UsbDevice) {
        try {
            usbDevice = device
            val driver = UsbSerialProber.getDefaultProber().probeDevice(device)
            
            if (driver == null) {
                Log.e(TAG, "No driver available for device")
                return
            }
            
            connection = usbManager.openDevice(device)
            if (connection == null) {
                Log.e(TAG, "Failed to open device connection")
                return
            }
            
            serialPort = driver.ports[0]
            serialPort?.open(connection)
            serialPort?.setParameters(
                BAUD_RATE,
                8,
                UsbSerialPort.STOPBITS_1,
                UsbSerialPort.PARITY_NONE
            )
            
            Log.d(TAG, "USB Serial device connected successfully")
            startSendingData()
            
        } catch (e: Exception) {
            Log.e(TAG, "Error connecting to USB device", e)
            disconnect()
        }
    }
    
    private fun startSendingData() {
        sendingJob = CoroutineScope(Dispatchers.IO).launch {
            for (data in dataQueue) {
                try {
                    serialPort?.write(data, WRITE_TIMEOUT)
                } catch (e: Exception) {
                    Log.e(TAG, "Error sending data via USB", e)
                }
            }
        }
    }
    
    fun sendCameraFrame(cameraIndex: Int, frameData: ByteArray) {
        // For testing: save to file instead of USB
        val timestamp = System.currentTimeMillis()
        val filename = "/sdcard/Download/camera${cameraIndex}_${timestamp}.raw"
        try {
            java.io.File(filename).writeBytes(frameData)
            Log.d(TAG, "Saved camera $cameraIndex frame: ${frameData.size} bytes to $filename")
        } catch (e: Exception) {
            Log.e(TAG, "Error saving frame", e)
        }

        // Original USB code (commented for testing)
        /*
        if (isConnected()) {
            val header = if (cameraIndex == 0) FRAME_HEADER_CAMERA1 else FRAME_HEADER_CAMERA2
            val packet = createDataPacket(header, frameData)
            
            CoroutineScope(Dispatchers.IO).launch {
                dataQueue.trySend(packet)
            }
        }
        */
    }

    fun sendAudioData(audioData: ByteArray) {
        // For testing: save to file instead of USB
        val timestamp = System.currentTimeMillis()
        val filename = "/sdcard/Download/audio_${timestamp}.raw"
        try {
            java.io.File(filename).writeBytes(audioData)
            Log.d(TAG, "Saved audio data: ${audioData.size} bytes to $filename")
        } catch (e: Exception) {
            Log.e(TAG, "Error saving audio", e)
        }

        // Original USB code (commented for testing)
        /*
        if (isConnected()) {
            val packet = createDataPacket(FRAME_HEADER_AUDIO, audioData)
            
            CoroutineScope(Dispatchers.IO).launch {
                dataQueue.trySend(packet)
            }
        }
        */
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
        sendingJob?.cancel()
        
        try {
            serialPort?.close()
        } catch (e: Exception) {
            Log.e(TAG, "Error closing serial port", e)
        }
        
        connection?.close()
        
        usbDevice = null
        connection = null
        serialPort = null
        
        Log.d(TAG, "USB connection closed")
    }
    
    fun cleanup() {
        try {
            context.unregisterReceiver(usbReceiver)
        } catch (e: Exception) {
            Log.e(TAG, "Error unregistering USB receiver", e)
        }
        disconnect()
    }
    
    fun isConnected(): Boolean {
        return serialPort?.isOpen == true
    }
}
