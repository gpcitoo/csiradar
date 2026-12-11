package com.example.csiradar

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme {
                val context = LocalContext.current
                val sessionLogger = remember(context) { RadarSessionLogger(context) }
                val profileManager = remember(context) { CalibrationProfileManager(context) }
                val udpListener = remember(sessionLogger, profileManager) {
                    UdpRadarListener(
                        port = 4210,
                        sessionLogger = sessionLogger,
                        profileManager = profileManager
                    )
                }

                LaunchedEffect(udpListener) {
                    udpListener.startListening()
                }

                RadarScreen(listener = udpListener)
            }
        }
    }
}