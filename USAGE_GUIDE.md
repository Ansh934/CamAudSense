# CamAudSense - Dual Camera USB Streaming App

## Overview

CamAudSense is an Android application that captures video from two cameras simultaneously along with audio, and streams the data to a PC via USB serial connection. This is perfect for creating dual-camera recording setups, security systems, or research applications.

## How the App Works

### Architecture Components

1. **MainActivity**: The main UI with permission handling and control interface
2. **StreamingViewModel**: Manages the streaming state and coordinates all components
3. **DualCameraManager**: Handles dual camera capture (1280x720 resolution)
4. **AudioCaptureManager**: Records stereo audio at 44.1kHz, 16-bit PCM
5. **UsbCommunicationManager**: Manages USB serial communication with custom protocol
6. **UI Components**: Control panel and information display

### Data Flow

```
Android Device                           PC
┌─────────────────┐    USB Serial    ┌─────────────────┐
│ Camera 1 (YUV)  │ ──┐              │                 │
│ Camera 2 (YUV)  │ ──┼─────────────→│ usb_receiver.py │
│ Audio (PCM)     │ ──┘              │                 │
└─────────────────┘                  └──���──────────────┘
```

### USB Protocol

Each data packet contains:
- **Header (1 byte)**: `0x01` = Camera 1, `0x02` = Camera 2, `0x03` = Audio
- **Timestamp (8 bytes)**: Unix timestamp in milliseconds
- **Data Size (4 bytes)**: Size of the payload
- **Data**: Raw camera frame (YUV420) or audio data (PCM 16-bit stereo)
- **End Marker (1 byte)**: `0xFF`

## Setup Instructions

### Prerequisites

1. **Android Device**: 
   - Android 7.0+ (API 24+)
   - Dual rear cameras (or at least one camera)
   - USB debugging capability
   - Microphone access

2. **PC/Linux System**:
   - Python 3.6+
   - USB cable for connection
   - Available USB serial port

### Android App Installation

1. Build and install the APK:
```bash
cd /home/ansh/AndroidStudioProjects/CamAudSense
./gradlew assembleDebug
adb install app/build/outputs/apk/debug/app-debug.apk
```

2. Grant required permissions when prompted:
   - Camera access
   - Microphone access

### PC Receiver Setup

1. Install Python dependencies:
```bash
cd /home/ansh/AndroidStudioProjects/CamAudSense/pc_receiver
pip install -r requirements.txt
```

2. Find your USB serial port:
```bash
# On Linux
ls /dev/ttyUSB* /dev/ttyACM*
# Common ports: /dev/ttyUSB0, /dev/ttyACM0

# On Windows
# Check Device Manager for COM ports (COM3, COM4, etc.)

# On macOS
ls /dev/cu.usbserial-*
```

3. Update the COM port in `usb_receiver.py`:
```python
COM_PORT = "/dev/ttyUSB0"  # Update this to your actual port
```

## How to Use

### Step 1: Connect Hardware

1. Connect your Android device to PC via USB cable
2. Enable **Developer Options** on Android:
   - Go to Settings → About Phone
   - Tap "Build Number" 7 times
   - Go back to Settings → Developer Options
   - Enable "USB Debugging"

### Step 2: Check USB Connection

Verify USB debugging is working:
```bash
adb devices
# Should show your device
```

### Step 3: Start the Receiver (PC Side)

```bash
cd /home/ansh/AndroidStudioProjects/CamAudSense/pc_receiver
python usb_receiver.py
```

You should see:
```
Connected to /dev/ttyUSB0 at 115200 baud
Starting to receive data... Press Ctrl+C to stop
```

### Step 4: Start Streaming (Android Side)

1. Open the CamAudSense app on your Android device
2. Grant Camera and Microphone permissions when prompted
3. Tap the **"Start Streaming"** button
4. You should see status indicators turn green:
   - ✅ Camera (Connected)
   - ✅ Audio (Recording)
   - ✅ USB (Connected)

### Step 5: Monitor Data Flow

On your PC terminal, you should see output like:
```
[14:32:15.123] Camera 1 frame: 921600 bytes
[14:32:15.156] Audio data: 8192 bytes
[14:32:15.189] Camera 2 frame: 921600 bytes
[14:32:15.223] Audio data: 8192 bytes

Statistics: Cam1=150, Cam2=150, Audio=300
```

## Testing Without Hardware

If you don't have a USB serial connection, you can still test the app:

### 1. ADB Port Forwarding Method

Create a virtual serial connection using ADB:

```bash
# Forward a local port to the Android device
adb forward tcp:8080 tcp:8080
```

Then modify the USB communication to use network sockets instead of serial.

### 2. File Output Method

Modify the `UsbCommunicationManager` to write data to files instead of USB:

```kotlin
// In UsbCommunicationManager.kt, replace sendCameraFrame with:
fun sendCameraFrame(cameraIndex: Int, frameData: ByteArray) {
    val timestamp = System.currentTimeMillis()
    val filename = "/sdcard/camera${cameraIndex}_${timestamp}.raw"
    File(filename).writeBytes(frameData)
    Log.d(TAG, "Saved frame to $filename")
}
```

### 3. Network Streaming Method

You can modify the app to stream over WiFi instead of USB by replacing the USB communication with socket connections.

## Troubleshooting

### App Crashes
- **Permission Issues**: Ensure camera and microphone permissions are granted
- **USB Connection**: Check if USB debugging is enabled and device is connected

### No Data Received on PC
- **Wrong Port**: Verify the COM port in `usb_receiver.py`
- **Baud Rate**: Ensure both sides use 115200 baud
- **USB Cable**: Try a different USB cable (some are charge-only)

### Poor Performance
- **Reduce Resolution**: Modify `IMAGE_WIDTH` and `IMAGE_HEIGHT` in `DualCameraManager`
- **Lower Frame Rate**: Add delays between captures
- **Audio Buffer**: Adjust `BUFFER_SIZE_MULTIPLIER` in `AudioCaptureManager`

## Output Files

The PC receiver saves data to:
```
output/
├── camera1/           # Camera 1 frames (.raw files)
├── camera2/           # Camera 2 frames (.raw files)
└── audio/             # Audio packets (.raw files)
```

## Advanced Usage

### Converting Raw Files

Convert camera frames to viewable images:
```python
import numpy as np
from PIL import Image

# Load YUV420 frame (example)
width, height = 1280, 720
yuv_data = np.fromfile('frame_000001.raw', dtype=np.uint8)
# Convert YUV to RGB (requires additional processing)
```

Convert audio to playable format:
```python
import numpy as np
import soundfile as sf

# Load PCM audio
audio_data = np.fromfile('audio_000001.raw', dtype=np.int16)
# Reshape for stereo (2 channels)
audio_stereo = audio_data.reshape(-1, 2)
sf.write('output.wav', audio_stereo, 44100)
```

## Performance Specifications

- **Camera Resolution**: 1280x720 (HD)
- **Camera Format**: YUV_420_888
- **Audio**: 44.1kHz, 16-bit, Stereo PCM
- **USB Baud Rate**: 115200
- **Typical Data Rate**: ~2-5 MB/s (depending on content)

## Development Notes

The app uses modern Android development practices:
- **Jetpack Compose** for UI
- **Camera2 API** for camera access
- **AudioRecord** for audio capture
- **USB Serial library** for communication
- **Kotlin Coroutines** for async operations
- **MVVM architecture** with ViewModel

This makes it a great reference for Android camera and audio streaming applications!
