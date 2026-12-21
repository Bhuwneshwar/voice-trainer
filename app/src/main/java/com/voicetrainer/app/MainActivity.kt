package com.voicetrainer.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.voicetrainer.app.ui.navigation.VoiceTrainerRoot
import com.voicetrainer.app.ui.theme.VoiceTrainerTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            VoiceTrainerTheme {
                VoiceTrainerRoot()
            }
        }
    }
}
