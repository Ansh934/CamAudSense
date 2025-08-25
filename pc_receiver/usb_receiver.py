"""
PC-side USB Receiver for Dual Camera Stream
==========================================

This Python script demonstrates how to receive and process the dual camera
and audio streams from the Android app via USB serial connection.

Requirements:
- pyserial: pip install pyserial
- numpy: pip install numpy
- opencv-python: pip install opencv-python (for image processing)

Usage:
1. Connect your Android device via USB
2. Enable USB debugging
3. Run the Android app to start streaming
4. Update the COM_PORT variable below to match your system
5. Run this script: python usb_receiver.py
"""

import serial
import struct
import time
import numpy as np
from datetime import datetime
import os

class USBStreamReceiver:
    def __init__(self, port, baud_rate=115200):
        self.port = port
        self.baud_rate = baud_rate
        self.serial_conn = None
        
        # Protocol constants
        self.FRAME_HEADER_CAMERA1 = 0x01
        self.FRAME_HEADER_CAMERA2 = 0x02
        self.FRAME_HEADER_AUDIO = 0x03
        self.FRAME_END_MARKER = 0xFF
        
        # Statistics
        self.camera1_frames = 0
        self.camera2_frames = 0
        self.audio_packets = 0
        
        # Create output directories
        os.makedirs("output/camera1", exist_ok=True)
        os.makedirs("output/camera2", exist_ok=True)
        os.makedirs("output/audio", exist_ok=True)
    
    def connect(self):
        """Connect to the USB serial port"""
        try:
            self.serial_conn = serial.Serial(
                port=self.port,
                baudrate=self.baud_rate,
                bytesize=serial.EIGHTBITS,
                parity=serial.PARITY_NONE,
                stopbits=serial.STOPBITS_ONE,
                timeout=1
            )
            print(f"Connected to {self.port} at {self.baud_rate} baud")
            return True
        except Exception as e:
            print(f"Failed to connect: {e}")
            return False
    
    def disconnect(self):
        """Disconnect from the USB serial port"""
        if self.serial_conn and self.serial_conn.is_open:
            self.serial_conn.close()
            print("Disconnected from USB")
    
    def read_packet(self):
        """Read a complete packet from the serial connection"""
        if not self.serial_conn or not self.serial_conn.is_open:
            return None
        
        try:
            # Read header
            header_byte = self.serial_conn.read(1)
            if not header_byte:
                return None
            
            header = header_byte[0]
            
            # Validate header
            if header not in [self.FRAME_HEADER_CAMERA1, self.FRAME_HEADER_CAMERA2, self.FRAME_HEADER_AUDIO]:
                print(f"Invalid header: 0x{header:02x}")
                return None
            
            # Read timestamp (8 bytes)
            timestamp_data = self.serial_conn.read(8)
            if len(timestamp_data) != 8:
                return None
            timestamp = struct.unpack('>Q', timestamp_data)[0]  # Big-endian long long
            
            # Read data size (4 bytes)
            size_data = self.serial_conn.read(4)
            if len(size_data) != 4:
                return None
            data_size = struct.unpack('>I', size_data)[0]  # Big-endian int
            
            # Read actual data
            data = self.serial_conn.read(data_size)
            if len(data) != data_size:
                return None
            
            # Read end marker
            end_marker = self.serial_conn.read(1)
            if not end_marker or end_marker[0] != self.FRAME_END_MARKER:
                print(f"Invalid end marker: 0x{end_marker[0]:02x if end_marker else 'None'}")
                return None
            
            return {
                'header': header,
                'timestamp': timestamp,
                'data': data,
                'size': data_size
            }
            
        except Exception as e:
            print(f"Error reading packet: {e}")
            return None
    
    def process_camera_frame(self, camera_index, data, timestamp):
        """Process camera frame data"""
        try:
            if camera_index == 1:
                self.camera1_frames += 1
                filename = f"output/camera1/frame_{self.camera1_frames:06d}_{timestamp}.raw"
            else:
                self.camera2_frames += 1
                filename = f"output/camera2/frame_{self.camera2_frames:06d}_{timestamp}.raw"
            
            # Save raw frame data
            with open(filename, 'wb') as f:
                f.write(data)
            
            print(f"Camera {camera_index} frame {self.camera1_frames if camera_index == 1 else self.camera2_frames} saved")
            
        except Exception as e:
            print(f"Error processing camera frame: {e}")
    
    def process_audio_data(self, data, timestamp):
        """Process audio data"""
        try:
            self.audio_packets += 1
            filename = f"output/audio/audio_{self.audio_packets:06d}_{timestamp}.raw"
            
            # Save raw audio data
            with open(filename, 'wb') as f:
                f.write(data)
            
            print(f"Audio packet {self.audio_packets} saved ({len(data)} bytes)")
            
        except Exception as e:
            print(f"Error processing audio data: {e}")
    
    def start_receiving(self):
        """Start receiving and processing data"""
        print("Starting to receive data... Press Ctrl+C to stop")
        
        try:
            while True:
                packet = self.read_packet()
                if packet:
                    header = packet['header']
                    timestamp = packet['timestamp']
                    data = packet['data']
                    
                    dt = datetime.fromtimestamp(timestamp / 1000.0)
                    print(f"[{dt.strftime('%H:%M:%S.%f')[:-3]}] ", end="")
                    
                    if header == self.FRAME_HEADER_CAMERA1:
                        print(f"Camera 1 frame: {len(data)} bytes")
                        self.process_camera_frame(1, data, timestamp)
                    elif header == self.FRAME_HEADER_CAMERA2:
                        print(f"Camera 2 frame: {len(data)} bytes")
                        self.process_camera_frame(2, data, timestamp)
                    elif header == self.FRAME_HEADER_AUDIO:
                        print(f"Audio data: {len(data)} bytes")
                        self.process_audio_data(data, timestamp)
                    
                    # Print statistics every 100 packets
                    total_packets = self.camera1_frames + self.camera2_frames + self.audio_packets
                    if total_packets % 100 == 0:
                        print(f"\nStatistics: Cam1={self.camera1_frames}, Cam2={self.camera2_frames}, Audio={self.audio_packets}\n")
                
        except KeyboardInterrupt:
            print("\nStopping receiver...")
        except Exception as e:
            print(f"Error in main loop: {e}")

def main():
    # Update this to match your system's COM port
    # On Windows: "COM3", "COM4", etc.
    # On Linux: "/dev/ttyUSB0", "/dev/ttyACM0", etc.
    # On macOS: "/dev/cu.usbserial-xxx"
    
    COM_PORT = "/dev/ttyACM0"  # Update this!
    
    receiver = USBStreamReceiver(COM_PORT)
    
    if receiver.connect():
        try:
            receiver.start_receiving()
        finally:
            receiver.disconnect()
    else:
        print("Failed to connect to USB port")
        print("Make sure:")
        print("1. Android device is connected via USB")
        print("2. USB debugging is enabled")
        print("3. The Android app is running and streaming")
        print("4. The COM_PORT variable is set correctly")

if __name__ == "__main__":
    main()
