package com.ziontechnyp.churchadmin

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

class AdminMainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        setContent {
            val adminColors = lightColorScheme(
                primary = Color(0xFF294DAA),
                onPrimary = Color.White,
                primaryContainer = Color(0xFFEAF0FF),
                onPrimaryContainer = Color(0xFF182B5B),
                secondary = Color(0xFF16856E),
                onSecondary = Color.White,
                background = Color(0xFFF4F6FB),
                onBackground = Color(0xFF182230),
                surface = Color.White,
                onSurface = Color(0xFF182230),
                surfaceVariant = Color(0xFFF0F3F8),
                onSurfaceVariant = Color(0xFF667085),
                error = Color(0xFFB54708)
            )
            MaterialTheme(colorScheme = adminColors) {
                ZionAdminScreen(onExit = { finish() })
            }
        }
    }
}
