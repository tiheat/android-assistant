package com.tiago.androidassistant

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.tiago.androidassistant.ui.AppNavHost
import com.tiago.androidassistant.ui.theme.AndroidAssistantTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            AndroidAssistantTheme {
                AppNavHost()
            }
        }
    }
}
