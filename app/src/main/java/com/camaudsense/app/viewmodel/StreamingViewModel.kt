package com.camaudsense.app.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.camaudsense.app.managers.audio.AudioCaptureManager
import com.camaudsense.app.managers.camera.DualCameraManager
import com.camaudsense.app.managers.usb.UsbCommunicationManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class StreamingState(
    val isStreaming: Boolean = false,
    val cameraConnected: Boolean = false,
    val audioRecording: Boolean = false,
    val usbConnected: Boolean = false,
    val camera1FrameCount: Long = 0,
    val camera2FrameCount: Long = 0,
    val audioDataCount: Long = 0,
    val lastError: String? = null
)

class StreamingViewModel(application: Application) : AndroidViewModel(application) {
    
    private val _streamingState = MutableStateFlow(StreamingState())
    val streamingState: StateFlow<StreamingState> = _streamingState.asStateFlow()
    
    private lateinit var dualCameraManager: DualCameraManager
    private lateinit var audioCaptureManager: AudioCaptureManager
    private lateinit var usbCommunicationManager: UsbCommunicationManager
    
    private var camera1FrameCount = 0L
    private var camera2FrameCount = 0L
    private var audioDataCount = 0L
    
    init {
        initializeManagers()
    }
    
    private fun initializeManagers() {
        // Initialize USB communication manager
        usbCommunicationManager = UsbCommunicationManager(getApplication()) { it ->
            // USB connection state changed
            viewModelScope.launch {
                if (!it) {
                    // If USB disconnected, stop streaming
                    stopStreaming()
                }
            }
            updateStreamingState(usbConnected = it)
        }
        usbCommunicationManager.initialize()
        
        // Initialize dual camera manager
        dualCameraManager = DualCameraManager(getApplication()) { frameData, cameraIndex ->
            // Handle camera frame data
            viewModelScope.launch {
                if (cameraIndex == 0) {
                    camera1FrameCount++
                } else {
                    camera2FrameCount++
                }
                
                // Send frame via USB
                usbCommunicationManager.sendCameraFrame(cameraIndex, frameData)
                
                updateStreamingState()
            }
        }
        
        // Initialize audio capture manager
        audioCaptureManager = AudioCaptureManager { audioData ->
            // Handle audio data
            viewModelScope.launch {
                audioDataCount++
                
                // Send audio via USB
                usbCommunicationManager.sendAudioData(audioData)
                
                updateStreamingState()
            }
        }
    }
    
    fun startStreaming() {
        viewModelScope.launch {
            try {
                // Start background thread for camera
                dualCameraManager.startBackgroundThread()
                
                // Open cameras
                dualCameraManager.openCameras()
                
                // Start audio recording
                audioCaptureManager.startRecording()
                
                updateStreamingState(
                    isStreaming = true,
                    cameraConnected = true,
                    audioRecording = true,
                    usbConnected = usbCommunicationManager.isConnected()
                )
                
            } catch (e: Exception) {
                updateStreamingState(lastError = "Failed to start streaming: ${e.message}")
            }
        }
    }
    
    fun stopStreaming() {
        viewModelScope.launch {
            try {
//                dualCameraManager.stopCapture()
                audioCaptureManager.stopRecording()
                
                updateStreamingState(isStreaming = false, cameraConnected = false, audioRecording = false)
            } catch (e: Exception) {
                updateStreamingState(lastError = "Error stopping streaming: ${e.message}")
            }
        }
    }

    // Add method to trigger USB diagnostics
    fun refreshUsbDevices() {
        usbCommunicationManager.refreshDevices()
    }

    fun testUsbSupport() {
        usbCommunicationManager.testUsbHostSupport()
    }

    fun clearError() {
        updateStreamingState(lastError = null)
    }
    
    private fun updateStreamingState(
        isStreaming: Boolean? = null,
        cameraConnected: Boolean? = null,
        audioRecording: Boolean? = null,
        usbConnected: Boolean? = null,
        lastError: String? = null
    ) {
        _streamingState.value = _streamingState.value.copy(
            isStreaming = isStreaming ?: _streamingState.value.isStreaming,
            cameraConnected = cameraConnected ?: _streamingState.value.cameraConnected,
            audioRecording = audioRecording ?: _streamingState.value.audioRecording,
            usbConnected = usbConnected ?: usbCommunicationManager.isConnected(),
            camera1FrameCount = camera1FrameCount,
            camera2FrameCount = camera2FrameCount,
            audioDataCount = audioDataCount,
            lastError = lastError
        )
    }
    
    override fun onCleared() {
        super.onCleared()
        stopStreaming()
        usbCommunicationManager.cleanup()
    }
}
