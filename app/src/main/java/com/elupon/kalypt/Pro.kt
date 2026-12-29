@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)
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
import android.content.Context
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.platform.LocalClipboardManager
import org.json.JSONArray
import org.json.JSONObject

enum class Kind(val title: String, private val file: String, val url: String, val info: String) {
    BASE("Kalypt 1 Base", "kalypt-1-base.gguf", "", "встроена"),
    PRO("Kalypt 1 Professional", "kalypt-1-pro.gguf",
        "https://huggingface.co/unsloth/Qwen3.5-4B-GGUF/resolve/main/Qwen3.5-4B-Q4_K_M.gguf", "около 3 ГБ, нужно от 8 ГБ ОЗУ"),
    ULTIMATE("Kalypt 1 Ultimate", "kalypt-1-ultimate.gguf",
        "https://huggingface.co/unsloth/Qwen3.5-9B-GGUF/resolve/main/Qwen3.5-9B-Q4_K_M.gguf", "около 6 ГБ, нужно от 12 ГБ ОЗУ");
    fun path(c: Context) = File(c.filesDir, file)
}

/** Загрузка с продолжением после обрыва. */
private fun download(c: Context, kind: Kind, progress: (Int) -> Unit) {
    val part = File(kind.path(c).path + ".part")
    val connection = java.net.URL(kind.url).openConnection() as java.net.HttpURLConnection
    val have = part.length()
    if (have > 0) connection.setRequestProperty("Range", "bytes=$have-")
    val resumed = connection.responseCode == 206
    check(connection.responseCode == 200 || resumed) { "HTTP ${connection.responseCode}" }
    var done = if (resumed) have else 0L
    val total = done + connection.contentLengthLong
    connection.inputStream.use { input ->
        java.io.FileOutputStream(part, resumed).use { out ->
            val buf = ByteArray(1 shl 20)
            while (true) {
                val n = input.read(buf); if (n < 0) break
                out.write(buf, 0, n); done += n
                progress((done * 100 / total).toInt())
            }
        }
    }
    check(done == total && part.renameTo(kind.path(c))) { "файл скачан не полностью" }
}

@Composable
fun ModelList(modifier: Modifier, selected: Kind, busy: Boolean, choose: (Kind) -> Unit) {
    val c = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Kind.entries.forEach { kind ->
            val exists = kind == Kind.BASE || (state.length >= 0 && kind.path(c).exists())
            ElevatedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text(kind.title + if (kind == selected) " ✓" else "", style = MaterialTheme.typography.titleMedium)
                    Text(kind.info)
                    Button(enabled = !busy && !loading, onClick = {
                        if (exists) choose(kind) else {
                            loading = true
                            // не отменяется при уходе с экрана
                            kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch {
                                state = runCatching { download(c, kind) { state = "${kind.title}: $it%" }; "Готово" }.getOrElse { "Ошибка: ${it.message}. Нажмите ещё раз, загрузка продолжится." }
                                loading = false
                            }
                        }
                    }) { Text(if (exists) "Выбрать" else "Скачать") }
                }
            }
        }
        if (loading) LoadingIndicator()
        Text(state, color = MaterialTheme.colorScheme.onBackground)
    }
}

object Chats {
    private fun dir(c: Context) = File(c.filesDir, "chats").apply { mkdirs() }
    private fun file(c: Context, id: Long) = File(dir(c), "$id.json")
    fun ids(c: Context) = dir(c).list().orEmpty().mapNotNull { it.removeSuffix(".json").toLongOrNull() }.sortedDescending()
    fun delete(c: Context, id: Long) { file(c, id).delete() }
    fun save(c: Context, id: Long, list: List<Msg>) {
        val array = JSONArray()
        list.forEach { array.put(JSONObject().put("u", it.user).put("t", it.text).put("f", it.file).put("d", it.data).put("o", JSONArray(it.files))) }
        file(c, id).writeText(array.toString())
    }
    fun load(c: Context, id: Long): List<Msg> = runCatching {
        val a = JSONArray(file(c, id).readText())
        List(a.length()) { i ->
            val o = a.getJSONObject(i); val f = o.getJSONArray("o")
            Msg(o.getBoolean("u"), o.getString("t"), o.getString("f"), o.getString("d"), List(f.length()) { f.getString(it) })
        }
    }.getOrDefault(emptyList())
}

@Composable
fun ChatList(modifier: Modifier, busy: Boolean, create: () -> Unit, open: (Long) -> Unit, removed: (Long) -> Unit) {
    val c = LocalContext.current.applicationContext
    var ids by remember { mutableStateOf(Chats.ids(c)) }
    Button(create, enabled = !busy) { Text("Новый чат") }
    LazyColumn(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(ids, key = { it }) { id ->
            val title = remember(id) { Chats.load(c, id).firstOrNull()?.text?.take(60) ?: "Пустой чат" }
            ElevatedCard({ open(id) }, Modifier.animateItem().fillMaxWidth(), enabled = !busy) {
                Row(Modifier.padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, Modifier.weight(1f))
                    TextButton({ Chats.delete(c, id); ids = Chats.ids(c); removed(id) }, enabled = !busy) { Text("Удалить") }
                }
            }
        }
    }
}

fun webSearch(query: String): String = runCatching {
    val url = "https://html.duckduckgo.com/html/?q=" + java.net.URLEncoder.encode(query.take(200), "UTF-8")
    val connection = java.net.URL(url).openConnection()
    connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14)")
    connection.connectTimeout = 10000; connection.readTimeout = 10000
    val html = connection.getInputStream().bufferedReader().use { it.readText() }
    fun clean(s: String) = android.text.Html.fromHtml(s, 0).toString().trim()
    val titles = Regex("class=\"result__a\"[^>]*>(.*?)</a>", RegexOption.DOT_MATCHES_ALL).findAll(html).map { clean(it.groupValues[1]) }
    val texts = Regex("class=\"result__snippet\"[^>]*>(.*?)</a>", RegexOption.DOT_MATCHES_ALL).findAll(html).map { clean(it.groupValues[1]) }
    titles.zip(texts).take(4).joinToString("\n") { "- ${it.first}: ${it.second}" }
}.getOrDefault("")

fun saveBlocks(text: String, home: File) {
    Regex("<file name=\"([^\"]+)\">\\n?(.*?)</file>", RegexOption.DOT_MATCHES_ALL).findAll(text).forEach {
        val name = File(it.groupValues[1]).name
        runCatching {
            val file = File(home, name)
            if (file.exists()) file.copyTo(File(home, "$name.bak"), overwrite = true)
            file.writeText(it.groupValues[2])
        }
    }
}

private val token = Regex("(//[^\\n]*|(?<![\\w$])#[^\\n]*)|(\"(?:\\\\.|[^\"\\\\\\n])*\"|'(?:\\\\.|[^'\\\\\\n])*')|\\b(\\d+(?:\\.\\d+)?)\\b|" +
    "\\b(fun|val|var|def|class|if|else|elif|for|while|return|import|from|package|public|private|static|void|int|let|const|function|new|try|except|catch|in|true|false|null|None|True|False|echo|fi|then|do|done)\\b")

private fun highlight(code: String): AnnotatedString = buildAnnotatedString {
    append(code)
    val colors = listOf(Color(0xFF7F9F7F), Color(0xFFCE9178), Color(0xFFB5CEA8), Color(0xFF569CD6))
    token.findAll(code).forEach { m ->
        val group = (1..4).first { m.groups[it] != null }
        addStyle(SpanStyle(colors[group - 1]), m.range.first, m.range.last + 1)
    }
}

/** Текст сообщения с рамками для кода. */
@Composable
fun Rich(text: String) {
    val clipboard = LocalClipboardManager.current
    val normal = text.replace(Regex("<file name=\"([^\"]+)\">\\n?"), "\n```$1\n")
        .replace("<run>", "\n```sh\n").replace(Regex("</(file|run)>"), "\n```\n")
    normal.split("```").forEachIndexed { i, part ->
        if (i % 2 == 0) {
            if (part.isNotBlank()) SelectionContainer { Text(part.trim(), color = MaterialTheme.colorScheme.onSurface) }
        } else {
            val name = part.substringBefore('\n')
            val code = part.substringAfter('\n', "").trimEnd()
            Column(Modifier.padding(vertical = 6.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color(0xFF1E1E1E)).padding(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(name, Modifier.weight(1f), Color.LightGray, style = MaterialTheme.typography.labelMedium)
                    TextButton({ clipboard.setText(AnnotatedString(code)) }) { Text("Копировать") }
                }
                SelectionContainer(Modifier.horizontalScroll(rememberScrollState())) {
                    Text(highlight(code), color = Color(0xFFD4D4D4), fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall, softWrap = false)
                }
            }
        }
    }
}
