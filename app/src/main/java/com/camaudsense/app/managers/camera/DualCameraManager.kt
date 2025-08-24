package com.camaudsense.app.managers.camera

import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.*
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface
import com.camaudsense.app.constant.MY_TAG
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.concurrent.Executor

class DualCameraManager(
    private val context: Context,
    private val onFrameAvailable: (ByteArray, Int) -> Unit // camera index and frame data
) {
    private val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private var backgroundThread: HandlerThread? = null
    private var backgroundHandler: Handler? = null
    
    private var camera1: CameraDevice? = null
    private var camera2: CameraDevice? = null
    private var captureSession1: CameraCaptureSession? = null
    private var captureSession2: CameraCaptureSession? = null
    
    private var imageReader1: ImageReader? = null
    private var imageReader2: ImageReader? = null
    
    private val coroutineScope = CoroutineScope(Dispatchers.IO)
    
    companion object {
        private const val TAG = "DualCameraManager"
        private const val IMAGE_WIDTH = 1280
        private const val IMAGE_HEIGHT = 720
    }
    
    fun startBackgroundThread() {
        backgroundThread = HandlerThread("CameraBackground").also { it.start() }
        backgroundHandler = Handler(backgroundThread?.looper!!)
    }
    
    fun stopBackgroundThread() {
        backgroundThread?.quitSafely()
        try {
            backgroundThread?.join()
            backgroundThread = null
            backgroundHandler = null
        } catch (e: InterruptedException) {
            Log.e(TAG, "Error stopping background thread", e)
        }
    }
    
    fun openCameras() {
        try {
            val cameraIds = cameraManager.cameraIdList
            val rearCameras = mutableListOf<String>()
            
            // Find rear cameras
            for (cameraId in cameraIds) {
                val characteristics = cameraManager.getCameraCharacteristics(cameraId)
                val facing = characteristics.get(CameraCharacteristics.LENS_FACING)
                if (facing == CameraCharacteristics.LENS_FACING_BACK) {
                    rearCameras.add(cameraId)
                    Log.d(MY_TAG,cameraId)

                }
            }
            
            if (rearCameras.size >= 2) {
                Log.d(TAG, "Found ${rearCameras.size} rear cameras")
                openCamera(rearCameras[0], 0) // First rear camera
                openCamera(rearCameras[1], 1) // Second rear camera
            } else {
                Log.w(TAG, "Not enough rear cameras found: ${rearCameras.size}")
                // Fallback to available cameras
                if (cameraIds.isNotEmpty()) {
                    openCamera(cameraIds[0], 0)
                    if (cameraIds.size > 1) {
                        openCamera(cameraIds[1], 1)
                    }
                }
            }
        } catch (e: CameraAccessException) {
            Log.e(TAG, "Error accessing cameras", e)
        }
    }
    
    private fun openCamera(cameraId: String, cameraIndex: Int) {
        try {
            cameraManager.openCamera(cameraId, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    Log.d(TAG, "Camera $cameraIndex opened")
                    when (cameraIndex) {
                        0 -> {
                            camera1 = camera
                            createCaptureSession(camera, cameraIndex)
                        }
                        1 -> {
                            camera2 = camera
                            createCaptureSession(camera, cameraIndex)
                        }
                    }
                }
                
                override fun onDisconnected(camera: CameraDevice) {
                    Log.d(TAG, "Camera $cameraIndex disconnected")
                    camera.close()
                    when (cameraIndex) {
                        0 -> camera1 = null
                        1 -> camera2 = null
                    }
                }
                
                override fun onError(camera: CameraDevice, error: Int) {
                    Log.e(TAG, "Camera $cameraIndex error: $error")
                    camera.close()
                    when (cameraIndex) {
                        0 -> camera1 = null
                        1 -> camera2 = null
                    }
                }
            }, backgroundHandler)
        } catch (e: CameraAccessException) {
            Log.e(TAG, "Error opening camera $cameraIndex", e)
        } catch (e: SecurityException) {
            Log.e(TAG, "Camera permission not granted for camera $cameraIndex", e)
        }
    }
    
    private fun createCaptureSession(camera: CameraDevice, cameraIndex: Int) {
        try {
            val imageReader = ImageReader.newInstance(
                IMAGE_WIDTH, IMAGE_HEIGHT, ImageFormat.YUV_420_888, 2
            )
            
            imageReader.setOnImageAvailableListener({ reader ->
                val image = reader.acquireLatestImage()
                image?.let {
                    val buffer = it.planes[0].buffer
                    val data = ByteArray(buffer.remaining())
                    buffer.get(data)
                    
                    // Send frame data via callback
                    coroutineScope.launch {
                        onFrameAvailable(data, cameraIndex)
                    }
                    
                    it.close()
                }
            }, backgroundHandler)
            
            when (cameraIndex) {
                0 -> imageReader1 = imageReader
                1 -> imageReader2 = imageReader
            }
            
            val outputConfigurations = listOf(
                OutputConfiguration(imageReader.surface)
            )
            
            val sessionConfiguration = SessionConfiguration(
                SessionConfiguration.SESSION_REGULAR,
                outputConfigurations,
                Executor { it.run() },
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(session: CameraCaptureSession) {
                        Log.d(TAG, "Capture session $cameraIndex configured")
                        when (cameraIndex) {
                            0 -> captureSession1 = session
                            1 -> captureSession2 = session
                        }
                        startCapture(session, camera, imageReader.surface)
                    }
                    
                    override fun onConfigureFailed(session: CameraCaptureSession) {
                        Log.e(TAG, "Capture session $cameraIndex configuration failed")
                    }
                }
            )
            
            camera.createCaptureSession(sessionConfiguration)
        } catch (e: CameraAccessException) {
            Log.e(TAG, "Error creating capture session for camera $cameraIndex", e)
        }
    }
    
    private fun startCapture(session: CameraCaptureSession, camera: CameraDevice, surface: Surface) {
        try {
            val requestBuilder = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
            requestBuilder.addTarget(surface)
            
            val captureRequest = requestBuilder.build()
            session.setRepeatingRequest(captureRequest, null, backgroundHandler)
        } catch (e: CameraAccessException) {
            Log.e(TAG, "Error starting capture", e)
        }
    }
    
    fun closeCamera() {
        captureSession1?.close()
        captureSession2?.close()
        camera1?.close()
        camera2?.close()
        imageReader1?.close()
        imageReader2?.close()
        
        captureSession1 = null
        captureSession2 = null
        camera1 = null
        camera2 = null
        imageReader1 = null
        imageReader2 = null
    }
}
