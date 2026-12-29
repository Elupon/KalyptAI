package com.elupon.kalypt

import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.*
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import java.io.File

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { App() }
    }
}

/** Liquid Glass: полупрозрачная заливка и световой блик по кромке. */
@Composable
fun Modifier.surfaceStyle(glass: Boolean, color: Color, radius: Int = 26): Modifier {
    val shape = RoundedCornerShape(radius.dp)
    if (!glass) return clip(shape).background(color)
    if (Build.VERSION.SDK_INT >= 33) return liquid(color, radius)
    val shine = if (MaterialTheme.colorScheme.background.red < 0.5f) 0.14f else 0.55f
    return clip(shape)
        .background(Brush.verticalGradient(listOf(Color.White.copy(shine), color.copy(0.32f), color.copy(0.5f))))
        .border(1.dp, Brush.linearGradient(listOf(Color.White.copy(0.9f), Color.White.copy(0.08f), Color.White.copy(0.5f))), shape)
}

