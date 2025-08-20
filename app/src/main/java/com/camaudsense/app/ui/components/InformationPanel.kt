package com.camaudsense.app.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InformationPanel() {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "USB Protocol Information",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            
            InfoSection(
                title = "Data Format",
                content = """
                    Each frame is sent with the following structure:
                    • Header (1 byte): 0x01 = Camera 1, 0x02 = Camera 2, 0x03 = Audio
                    • Timestamp (8 bytes): Unix timestamp in milliseconds
                    • Data Size (4 bytes): Size of the actual data
                    • Data: Raw camera frame (YUV420) or audio data (PCM 16-bit stereo)
                    • End Marker (1 byte): 0xFF
                """.trimIndent()
            )
            
            InfoSection(
                title = "Camera Settings",
                content = """
                    • Resolution: 1280x720 (HD)
                    • Format: YUV_420_888
                    • Dual rear cameras if available
                    • Continuous capture mode
                """.trimIndent()
            )
            
            InfoSection(
                title = "Audio Settings", 
                content = """
                    • Sample Rate: 44.1 kHz
                    • Format: PCM 16-bit
                    • Channels: Stereo
                    • Raw unprocessed audio data
                """.trimIndent()
            )
            
            InfoSection(
                title = "USB Connection",
                content = """
                    • Baud Rate: 115200
                    • Data Bits: 8
                    • Stop Bits: 1
                    • Parity: None
                    • Flow Control: None
                """.trimIndent()
            )
            
            InfoSection(
                title = "PC Side Setup",
                content = """
                    On your PC, you'll need to:
                    1. Install USB serial drivers if needed
                    2. Create a program to read from the serial port
                    3. Parse the protocol format described above
                    4. Separate camera and audio streams based on headers
                    5. Process depth perception from dual camera feeds
                """.trimIndent()
            )
        }
    }
}

@Composable
private fun InfoSection(
    title: String,
    content: String
) {
    Column {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = content,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}
