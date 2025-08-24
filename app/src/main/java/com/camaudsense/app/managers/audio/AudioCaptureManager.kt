package com.camaudsense.app.managers.audio

import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import kotlinx.coroutines.*

class AudioCaptureManager(
    private val onAudioDataAvailable: (ByteArray) -> Unit
) {
    private var audioRecord: AudioRecord? = null
    private var isRecording = false
    private var recordingJob: Job? = null
    
    companion object {
        private const val TAG = "AudioCaptureManager"
        private const val SAMPLE_RATE = 44100
        private const val CHANNEL_CONFIG = AudioFormat.CHANNEL_IN_STEREO
        private const val AUDIO_FORMAT = AudioFormat.ENCODING_PCM_16BIT
        private const val BUFFER_SIZE_MULTIPLIER = 4
    }
    
    private val bufferSize = AudioRecord.getMinBufferSize(
        SAMPLE_RATE,
        CHANNEL_CONFIG,
        AUDIO_FORMAT
    ) * BUFFER_SIZE_MULTIPLIER
    
    fun startRecording() {
        try {
            if (isRecording) return
            
            audioRecord = AudioRecord(
                MediaRecorder.AudioSource.MIC,
                SAMPLE_RATE,
                CHANNEL_CONFIG,
                AUDIO_FORMAT,
                bufferSize
            )
            
            if (audioRecord?.state != AudioRecord.STATE_INITIALIZED) {
                Log.e(TAG, "AudioRecord initialization failed")
                return
            }
            
            audioRecord?.startRecording()
            isRecording = true
            
            recordingJob = CoroutineScope(Dispatchers.IO).launch {
                val audioBuffer = ByteArray(bufferSize)
                
                while (isRecording && isActive) {
                    val readBytes = audioRecord?.read(audioBuffer, 0, bufferSize) ?: 0
                    
                    if (readBytes > 0) {
                        // Create a copy of the buffer with only the read bytes
                        val audioData = audioBuffer.copyOf(readBytes)
                        onAudioDataAvailable(audioData)
                    }
                }
            }
            
            Log.d(TAG, "Audio recording started")
        } catch (e: SecurityException) {
            Log.e(TAG, "Microphone permission not granted", e)
        } catch (e: Exception) {
            Log.e(TAG, "Error starting audio recording", e)
        }
    }
    
    fun stopRecording() {
        isRecording = false
        recordingJob?.cancel()
        
        audioRecord?.apply {
            if (state == AudioRecord.STATE_INITIALIZED) {
                stop()
            }
            release()
        }
        audioRecord = null
        
        Log.d(TAG, "Audio recording stopped")
    }
    
    fun getAudioFormat(): AudioFormat {
        return AudioFormat.Builder()
            .setSampleRate(SAMPLE_RATE)
            .setChannelMask(CHANNEL_CONFIG)
            .setEncoding(AUDIO_FORMAT)
            .build()
    }
}
