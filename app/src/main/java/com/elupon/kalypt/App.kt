@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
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
import androidx.compose.foundation.lazy.itemsIndexed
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

private const val LIMIT = 3000

@Composable
fun App() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("ui", 0) }
    var glass by remember { mutableStateOf(prefs.getBoolean("glass", true)) }
    var dynamic by remember { mutableStateOf(prefs.getBoolean("dynamic", true)) }
    var speak by remember { mutableStateOf(prefs.getBoolean("speak", false)) }
    var theme by remember { mutableIntStateOf(prefs.getInt("theme", 0)) }
    var temp by remember { mutableFloatStateOf(prefs.getFloat("temp", 0.7f)) }
    var custom by remember { mutableStateOf(prefs.getString("custom", "")!!) }
    var screen by remember { mutableStateOf("chat") }
    var messages by remember { mutableStateOf(listOf<Msg>()) }
    var input by remember { mutableStateOf("") }
    var attached by remember { mutableStateOf<File?>(null) }
    var ready by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Загружаю Kalypt 1 Base…") }
    var files by remember { mutableStateOf(listOf<File>()) }
    var exporting by remember { mutableStateOf<File?>(null) }
    val home = remember { File(context.filesDir, "home").apply { mkdirs() } }
    val scope = rememberCoroutineScope()
    val list = rememberLazyListState()
    fun refresh() { files = home.listFiles()?.filter { it.isFile }?.sortedBy { it.name }.orEmpty() }

    val tts = remember { TextToSpeech(context.applicationContext) {} }
    DisposableEffect(Unit) { onDispose { tts.shutdown() } }

    LaunchedEffect(Unit) {
        refresh()
        ready = withContext(Dispatchers.IO) {
            runCatching { Llm.prepare(context.applicationContext) { status = "Готовлю модель: ${(it * 100).toInt()}%" } }.getOrDefault(false)
        }
        status = if (ready) "Спросите что-нибудь или прикрепите файл." else "Модель не загрузилась. Освободите память и перезапустите приложение."
    }
    LaunchedEffect(messages.size, messages.lastOrNull()?.text, screen) {
        if (messages.isNotEmpty()) list.scrollToItem(messages.size - 1, Int.MAX_VALUE / 2)
    }

    fun send() {
        if (!ready || busy || input.isBlank()) return
        val file = attached
        var data = ""
        if (file != null) {
            val text = runCatching { file.bufferedReader().use { r ->
                val buf = CharArray(LIMIT + 1); var n = 0
                while (n < buf.size) { val k = r.read(buf, n, buf.size - n); if (k < 0) break; n += k }
                String(buf, 0, n)
            } }.getOrDefault("")
            data = when {
                '\u0000' in text || '\uFFFD' in text -> "Прикреплён двоичный файл ${file.name}, ${file.length()} байт. Его содержимое тебе недоступно.\n"
                text.length > LIMIT -> "Начало файла ${file.name} (файл обрезан, не переписывай его):\n${text.take(LIMIT)}\n\n"
                else -> "Файл ${file.name}:\n$text\n\nЕсли просят изменить файл, верни его ПОЛНОСТЬЮ в виде <file name=\"${file.name}\">новое содержимое</file>.\n"
            }
        }
        val editable = if (data.startsWith("Файл ")) file!!.name else ""
        val history = messages + Msg(true, input.trim(), file?.name ?: "", data)
        input = ""; attached = null; busy = true
        messages = history + Msg(false, "", editable)
        val extra = "Файлы в домашней папке: ${files.take(20).joinToString { it.name }}. " +
            "Новый файл создавай в виде <file name=\"имя\">содержимое</file>. $custom"
        scope.launch(Dispatchers.Default) {
            Llm.reply(history, extra, temp) { messages = history + Msg(false, it, editable) }
            busy = false
            if (speak) tts.speak(messages.lastOrNull()?.text.orEmpty().take(3000), TextToSpeech.QUEUE_FLUSH, null, "r")
        }
    }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) scope.launch(Dispatchers.IO) {
            runCatching {
                val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "file"
                val safe = File(name).name
                var target = File(home, safe); var i = 1
                while (target.exists()) target = File(home, "${i++}_$safe")
                context.contentResolver.openInputStream(uri)!!.use { src -> target.outputStream().use { src.copyTo(it) } }
                attached = target; refresh()
            }
        }
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri: Uri? ->
        val file = exporting
        if (uri != null && file != null) scope.launch(Dispatchers.IO) {
            runCatching { context.contentResolver.openOutputStream(uri, "wt")!!.use { out -> file.inputStream().use { it.copyTo(out) } } }
        }
    }
    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val said = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull() ?: return@rememberLauncherForActivityResult
        when (said.lowercase().trim()) {
            "новый чат" -> if (!busy) messages = emptyList()
            "открой настройки", "настройки" -> screen = "settings"
            "открой файлы", "файлы" -> screen = "files"
            else -> { input = said; send() }
        }
    }
    fun listen() {
        tts.stop()
        runCatching {
            voice.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM))
        }.onFailure { status = "На телефоне нет распознавания речи." }
    }

    val dark = if (theme == 0) isSystemInDarkTheme() else theme == 2
    val colors = if (dynamic && Build.VERSION.SDK_INT >= 31) {
        if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    } else if (dark) darkColorScheme() else lightColorScheme()

    MaterialTheme(colors) {
        val c = MaterialTheme.colorScheme
        BackHandler(screen != "chat") { screen = "chat" }
        Box(Modifier.fillMaxSize().background(c.background).drawBehind {
            if (glass) listOf(c.primary to Offset(0f, size.height * .15f), c.tertiary to Offset(size.width, size.height * .5f),
                c.secondary to Offset(size.width * .2f, size.height)).forEach { (color, center) ->
                drawCircle(Brush.radialGradient(listOf(color.copy(.6f), Color.Transparent), center, size.width), size.width, center)
            }
        }) {
            AnimatedContent(screen, Modifier.fillMaxSize().systemBarsPadding().imePadding().padding(12.dp),
                transitionSpec = { (fadeIn() + slideInHorizontally { it / 4 }) togetherWith fadeOut() }, label = "screen") { current ->
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth().surfaceStyle(glass, c.surfaceContainer).padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        val title = when (current) { "settings" -> "Настройки"; "files" -> "Файлы"; else -> "Kalypt AI" }
                        Text(title, Modifier.weight(1f).padding(10.dp), c.onSurface, style = MaterialTheme.typography.titleLarge)
                        if (current == "chat") {
                            TextButton({ refresh(); screen = "files" }) { Text("Файлы") }
                            TextButton({ screen = "settings" }) { Text("Настройки") }
                        } else TextButton({ screen = "chat" }) { Text("Назад") }
                    }
                    when (current) {
                        "settings" -> Column(Modifier.weight(1f).surfaceStyle(glass, c.surfaceContainer).verticalScroll(rememberScrollState()).padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            fun save() = prefs.edit().putBoolean("glass", glass).putBoolean("dynamic", dynamic).putBoolean("speak", speak)
                                .putInt("theme", theme).putFloat("temp", temp).putString("custom", custom).apply()
                            Toggle("Liquid Glass", glass) { glass = it; save() }
                            Toggle("Цвета из обоев", dynamic) { dynamic = it; save() }
                            Toggle("Озвучивать ответы", speak) { speak = it; if (!it) tts.stop(); save() }
                            Text("Тема", color = c.onSurface)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf("Системная", "Светлая", "Тёмная").forEachIndexed { i, name ->
                                    FilterChip(theme == i, { theme = i; save() }, { Text(name) })
                                }
                            }
                            Text("Креативность: ${"%.1f".format(temp)}", color = c.onSurface)
                            Slider(temp, { temp = it }, valueRange = 0.1f..1.2f, onValueChangeFinished = { save() })
                            OutlinedTextField(custom, { custom = it.take(500); save() }, Modifier.fillMaxWidth(), label = { Text("Ваши инструкции для Kalypt") })
                            OutlinedButton({ messages = emptyList() }, enabled = !busy) { Text("Очистить чат") }
                            Text("Kalypt AI 1.1 от ELUPON. Kalypt 1 Base основана на Qwen3-1.7B (Apache 2.0). Движок llama.cpp (MIT).",
                                color = c.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                        }
                        "files" -> {
                            Button({ pick.launch(arrayOf("*/*")) }) { Text("Добавить файл") }
                            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(files, key = { it.name }) { f ->
                                    Column(Modifier.animateItem().fillMaxWidth().surfaceStyle(glass, c.surfaceContainerHigh, 20).padding(12.dp)) {
                                        Text("${f.name}, ${f.length()} байт", color = c.onSurface)
                                        Row {
                                            TextButton({ attached = f; screen = "chat" }) { Text("В чат") }
                                            TextButton({ exporting = f; export.launch(f.name) }) { Text("Сохранить на телефон") }
                                            TextButton({ f.delete(); if (attached == f) attached = null; refresh() }) { Text("Удалить") }
                                        }
                                    }
                                }
                            }
                        }
                        else -> {
                            if (messages.isEmpty()) Column(Modifier.weight(1f).fillMaxWidth(), Arrangement.Center, Alignment.CenterHorizontally) {
                                if (!ready) LoadingIndicator(Modifier.size(96.dp))
                                Text(status, Modifier.padding(24.dp), c.onBackground, style = MaterialTheme.typography.headlineSmall)
                            } else LazyColumn(Modifier.weight(1f), list, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                itemsIndexed(messages) { index, m ->
                                    Box(Modifier.animateItem().fillMaxWidth(), if (m.user) Alignment.CenterEnd else Alignment.CenterStart) {
                                        Column(Modifier.widthIn(max = 320.dp).animateContentSize()
                                            .surfaceStyle(glass, if (m.user) c.primaryContainer else c.surfaceContainerHigh, 22).padding(14.dp)) {
                                            if (m.user && m.file.isNotEmpty()) Text("Файл: ${m.file}", color = c.primary)
                                            if (!m.user && m.text.isEmpty()) LoadingIndicator(Modifier.size(40.dp))
                                            else SelectionContainer { Text(m.text, color = c.onSurface) }
                                            if (!m.user && !(busy && index == messages.lastIndex)) FileSave(m, home) { refresh() }
                                        }
                                    }
                                }
                            }
                            AnimatedVisibility(attached != null) {
                                InputChip(true, { attached = null }, { Text("${attached?.name} ✕") })
                            }
                            Column(Modifier.fillMaxWidth().surfaceStyle(glass, c.surfaceContainer, 30).padding(8.dp)) {
                                TextField(input, { input = it }, Modifier.fillMaxWidth(), maxLines = 5, placeholder = { Text("Сообщение") },
                                    colors = TextFieldDefaults.colors(focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                                        focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    TextButton({ pick.launch(arrayOf("*/*")) }) { Text("Файл") }
                                    TextButton({ listen() }, enabled = ready && !busy) { Text("Голос") }
                                    Spacer(Modifier.weight(1f))
                                    Button({ if (busy) Llm.stop() else send() }, enabled = ready && (busy || input.isNotBlank())) {
                                        Text(if (busy) "Стоп" else "Отправить")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Toggle(label: String, value: Boolean, change: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), MaterialTheme.colorScheme.onSurface)
        Switch(value, change)
    }
}

/** Кнопка записи файла из ответа модели. Прежняя версия остаётся рядом с расширением .bak. */
@Composable
private fun FileSave(m: Msg, home: File, done: () -> Unit) {
    val tagged = Regex("<file name=\"([^\"]+)\">\\n?(.*?)</file>", RegexOption.DOT_MATCHES_ALL).find(m.text)
    val fenced = if (m.file.isEmpty()) null else Regex("```[^\\n]*\\n(.*?)```", RegexOption.DOT_MATCHES_ALL).find(m.text)
    val name = File(tagged?.groupValues?.get(1) ?: m.file).name
    val body = tagged?.groupValues?.get(2) ?: fenced?.groupValues?.get(1) ?: return
    var saved by remember(body) { mutableStateOf(false) }
    FilledTonalButton(enabled = !saved, onClick = {
        saved = runCatching {
            val file = File(home, name)
            if (file.exists()) file.copyTo(File(home, "$name.bak"), overwrite = true)
            file.writeText(body)
        }.isSuccess
        done()
    }) { Text(if (saved) "Сохранено" else "Сохранить $name") }
}
