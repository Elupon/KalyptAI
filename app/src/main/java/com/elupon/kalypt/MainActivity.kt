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

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val dark = isSystemInDarkTheme()
            val colors = if (Build.VERSION.SDK_INT >= 31) {
                if (dark) dynamicDarkColorScheme(this) else dynamicLightColorScheme(this)
            } else if (dark) darkColorScheme() else lightColorScheme()
            MaterialTheme(colors) { Chat() }
        }
    }
}

/** Liquid Glass: полупрозрачная заливка и световой блик по кромке. */
@Composable
fun Modifier.surfaceStyle(glass: Boolean, color: Color, radius: Int = 26): Modifier {
    val shape = RoundedCornerShape(radius.dp)
    if (!glass) return clip(shape).background(color)
    val shine = if (isSystemInDarkTheme()) 0.14f else 0.55f
    return clip(shape)
        .background(Brush.verticalGradient(listOf(Color.White.copy(shine), color.copy(0.32f), color.copy(0.5f))))
        .border(1.dp, Brush.linearGradient(listOf(Color.White.copy(0.9f), Color.White.copy(0.08f), Color.White.copy(0.5f))), shape)
}

@Composable
fun Chat() {
    val context = LocalContext.current.applicationContext
    val prefs = remember { context.getSharedPreferences("ui", 0) }
    var glass by remember { mutableStateOf(prefs.getBoolean("glass", true)) }
    var messages by remember { mutableStateOf(listOf<Msg>()) }
    var input by remember { mutableStateOf("") }
    var ready by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Загружаю Kalypt 1 Base…") }
    var about by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val list = rememberLazyListState()
    val c = MaterialTheme.colorScheme

    LaunchedEffect(Unit) {
        ready = withContext(Dispatchers.IO) {
            runCatching {
                Llm.prepare(context) { status = "Первый запуск: готовлю модель, ${(it * 100).toInt()}%" }
            }.getOrDefault(false)
        }
        status = if (ready) "Спросите что-нибудь. Всё работает без интернета."
        else "Модель не загрузилась. Освободите место и память, затем перезапустите приложение."
    }
    LaunchedEffect(messages.size, messages.lastOrNull()?.text) {
        if (messages.isNotEmpty()) list.scrollToItem(messages.size - 1, Int.MAX_VALUE / 2)
    }

    fun send() {
        val history = messages + Msg(true, input.trim())
        input = ""
        busy = true
        messages = history + Msg(false, "…")
        scope.launch(Dispatchers.Default) {
            Llm.reply(history) { messages = history + Msg(false, it) }
            busy = false
        }
    }

    Box(Modifier.fillMaxSize().background(c.background).drawBehind {
        if (glass) listOf(
            Triple(c.primary, Offset(0f, size.height * 0.15f), 1.0f),
            Triple(c.tertiary, Offset(size.width, size.height * 0.5f), 0.9f),
            Triple(c.secondary, Offset(size.width * 0.2f, size.height), 1.1f),
        ).forEach { (color, center, k) ->
            val r = size.width * k
            drawCircle(Brush.radialGradient(listOf(color.copy(0.6f), Color.Transparent), center, r), r, center)
        }
    }) {
        Column(Modifier.fillMaxSize().systemBarsPadding().imePadding().padding(12.dp)) {
            Row(Modifier.fillMaxWidth().surfaceStyle(glass, c.surfaceContainer).padding(start = 18.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).clickable { about = true }.padding(vertical = 10.dp)) {
                    Text("Kalypt AI", style = MaterialTheme.typography.titleLarge, color = c.onSurface)
                    Text("Kalypt 1 Base", style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
                }
                TextButton(onClick = { glass = !glass; prefs.edit().putBoolean("glass", glass).apply() }) {
                    Text(if (glass) "Стекло" else "Обычный")
                }
                TextButton(enabled = !busy, onClick = { messages = emptyList() }) { Text("Новый чат") }
            }
            if (messages.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth().padding(32.dp), Alignment.Center) {
                    Text(status, color = c.onBackground, style = MaterialTheme.typography.headlineSmall)
                }
            } else {
                LazyColumn(Modifier.weight(1f).padding(vertical = 8.dp), list, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(messages) { m ->
                        Box(Modifier.fillMaxWidth(), if (m.user) Alignment.CenterEnd else Alignment.CenterStart) {
                            SelectionContainer(Modifier.widthIn(max = 320.dp)
                                .surfaceStyle(glass, if (m.user) c.primaryContainer else c.surfaceContainerHigh, 22)
                                .padding(horizontal = 16.dp, vertical = 11.dp)) {
                                Text(m.text, color = if (m.user && !glass) c.onPrimaryContainer else c.onSurface)
                            }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().surfaceStyle(glass, c.surfaceContainer, 30).padding(6.dp),
                verticalAlignment = Alignment.Bottom) {
                TextField(input, { input = it }, Modifier.weight(1f), maxLines = 5,
                    placeholder = { Text("Сообщение") },
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                        focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent))
                Button(enabled = ready && (busy || input.isNotBlank()), modifier = Modifier.padding(4.dp),
                    onClick = { if (busy) Llm.stop() else send() }) { Text(if (busy) "Стоп" else "Отправить") }
            }
        }
        if (about) AlertDialog(
            onDismissRequest = { about = false },
            confirmButton = { TextButton(onClick = { about = false }) { Text("Закрыть") } },
            title = { Text("О приложении") },
            text = { Text("Kalypt AI от ELUPON.\n\nЛицензии: Kalypt 1 Base основана на Qwen3-1.7B (Apache 2.0). Движок llama.cpp (MIT).") })
    }
}
