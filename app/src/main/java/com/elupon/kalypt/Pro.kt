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
        "https://huggingface.co/unsloth/Qwen3.5-9B-GGUF/resolve/main/Qwen3.5-9B-Q4_K_M.gguf", "около 6 ГБ, нужно от 12 ГБ ОЗУ"),
    ULTRA("Kalypt 1.5 Ultra Max", "kalypt-15-ultra-max.gguf",
        "https://huggingface.co/unsloth/Qwen3.8-27B-GGUF/resolve/main/Qwen3.8-27B-UD-IQ2_XXS.gguf",
        "около 9–10 ГБ. Внимание: запустится не на каждом смартфоне! Нужно от 16 ГБ ОЗУ, отвечает очень медленно, телефон будет греться."),
    IMAGE("Kalypt Dremir-Image Base", "dremir.gguf",
        "https://huggingface.co/haven-ai-companion/dreamshaper8-lcm-gguf/resolve/main/DreamShaper8_LCM_q4_0.gguf",
        "Картинки по слову «сгенерируй», около 1,6 ГБ"),
    FLAGSHIP("Kalypt 2.0 Ultra Max", "kalypt-2-00001-of-00002.gguf",
        "https://huggingface.co/unsloth/Qwen4-35B-A3B-GGUF/resolve/main/Qwen4-35B-A3B-UD-IQ1_S-00001-of-00002.gguf",
        "Около 22 ГБ. Внимание: запустится далеко не на каждом смартфоне! Нужно от 24 ГБ ОЗУ."),
    CODER("Kalypt Coder", "kalypt-coder.gguf",
        "https://huggingface.co/bartowski/Qwen2.5-Coder-14B-Instruct-GGUF/resolve/main/Qwen2.5-Coder-14B-Instruct-Q4_K_M.gguf",
        "Для программирования, около 9 ГБ. Запустится не на каждом смартфоне: нужно от 16 ГБ ОЗУ.");
    fun path(c: Context) = File(c.filesDir, file)
}

/** Загрузка с продолжением после обрыва. */
fun download(target: File, url: String, progress: (Int) -> Unit) {
    val part = File(target.path + ".part")
    val connection = java.net.URL(url).openConnection() as java.net.HttpURLConnection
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
    check(done == total && part.renameTo(target)) { "файл скачан не полностью" }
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
                    Text(kind.info, color = if (kind == Kind.ULTRA || kind == Kind.FLAGSHIP || kind == Kind.CODER) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                    Button(enabled = !busy && !loading && !(exists && kind == Kind.IMAGE), onClick = {
                        if (exists) choose(kind) else {
                            loading = true
                            // не отменяется при уходе с экрана
                            kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch {
                                state = runCatching {
                                    if (kind == Kind.FLAGSHIP) {
                                        val second = File(kind.path(c).path.replace("00001-of", "00002-of"))
                                        if (!second.exists()) download(second, kind.url.replace("00001-of", "00002-of")) { state = "${kind.title}, часть 2: $it%" }
                                    }
                                    download(kind.path(c), kind.url) { state = "${kind.title}: $it%" }; "Готово" }.getOrElse { "Ошибка: ${it.message}. Нажмите ещё раз, загрузка продолжится." }
                                loading = false
                            }
                        }
                    }) { Text(if (!exists) "Скачать" else if (kind == Kind.IMAGE) "Готова" else "Выбрать") }
                }
            }
        }
        Packs()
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

private fun fetch(url: String, body: String?): String = runCatching {
    val connection = java.net.URL(url).openConnection() as java.net.HttpURLConnection
    connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 Chrome/128.0 Mobile Safari/537.36")
    connection.setRequestProperty("Accept-Language", "ru,en;q=0.8")
    connection.connectTimeout = 10000; connection.readTimeout = 10000
    if (body != null) { connection.doOutput = true; connection.outputStream.use { it.write(body.toByteArray()) } }
    connection.inputStream.bufferedReader().use { it.readText() }
}.getOrDefault("")

private fun clean(s: String) = android.text.Html.fromHtml(s, 0).toString().trim()

fun webSearch(query: String): String {
    val q = "q=" + java.net.URLEncoder.encode(query.take(200), "UTF-8")
    fun parse(html: String, title: String, text: String): String {
        fun all(p: String) = Regex(p, RegexOption.DOT_MATCHES_ALL).findAll(html).map { clean(it.groupValues[1]) }.toList()
        return all(title).zip(all(text)).take(4).joinToString("\n") { "- ${it.first}: ${it.second.take(300)}" }
    }
    val main = parse(fetch("https://html.duckduckgo.com/html/", q),
        "class=\"result__a\"[^>]*>(.*?)</a>", "class=\"result__snippet\"[^>]*>(.*?)</a>")
    if (main.isNotEmpty()) {
        val pages = Regex("uddg=([^&\"]+)").findAll(fetch("https://html.duckduckgo.com/html/", q))
            .map { java.net.URLDecoder.decode(it.groupValues[1], "UTF-8") }.distinct().filter { "duckduckgo.com" !in it }.take(2)
            .map { url ->
                val body = fetch(url, null).take(300000)
                    .replace(Regex("(?is)<(script|style|nav|header|footer)[^>]*>.*?</\\1>"), " ")
                clean(body).replace(Regex("\\s+"), " ").take(1800)
            }.filter { it.length > 200 }.joinToString("\n\n")
        return main + "\n\nСодержимое страниц:\n" + pages
    }
    val lite = parse(fetch("https://lite.duckduckgo.com/lite/", q),
        "class=['\"]result-link['\"][^>]*>(.*?)</a>", "class=['\"]result-snippet['\"][^>]*>(.*?)</td>")
    if (lite.isNotEmpty()) return lite
    // запасной источник, если DuckDuckGo показал проверку на робота
    val wiki = fetch("https://ru.wikipedia.org/w/api.php?action=query&list=search&format=json&srlimit=4&sr" + "search=" + q.removePrefix("q="), null)
    return runCatching {
        val a = JSONObject(wiki).getJSONObject("query").getJSONArray("search")
        (0 until a.length()).joinToString("\n") { val o = a.getJSONObject(it); "- ${o.getString("title")} (Википедия): ${clean(o.getString("snippet"))}" }
    }.getOrDefault("")
}

/** Убирает лишние ``` вокруг содержимого тегов file и run. */
fun unfence(s: String): String {
    val lines = s.trim('\n').lines().toMutableList()
    if (lines.firstOrNull()?.trim()?.startsWith("```") == true) lines.removeAt(0)
    if (lines.lastOrNull()?.trim()?.startsWith("```") == true) lines.removeAt(lines.lastIndex)
    return lines.joinToString("\n")
}

/** Делит ответ на текст (name = null) и код. Незакрытый блок остаётся кодом. */
fun segments(text: String): List<Pair<String?, String>> {
    val out = mutableListOf<Pair<String?, String>>()
    val buf = StringBuilder()
    var name: String? = null
    var end = ""
    fun flush() {
        val body = if (end.startsWith("<")) unfence(buf.toString()) else buf.toString().trimEnd()
        if (name != null || body.isNotBlank()) out.add(name to body)
        buf.clear()
    }
    text.replace(Regex("(<file name=\"[^\"\n]*\">|<run>|</file>|</run>)"), "\n$1\n").lines().forEach { line ->
        val t = line.trim()
        if (name == null) {
            val open = when {
                t.startsWith("<file name=") -> t.substringAfter('"').substringBefore('"') to "</file>"
                t == "<run>" -> "sh" to "</run>"
                t.startsWith("```") -> t.trimStart('`').trim() to t.takeWhile { it == '`' }
                else -> null
            }
            if (open == null) buf.appendLine(line) else { flush(); name = open.first; end = open.second }
        } else {
            val closed = if (end.startsWith("<")) t == end else t.startsWith(end) && t.all { it == '`' }
            if (closed) { flush(); name = null; end = "" } else if (buf.isNotEmpty() || line.isNotBlank()) buf.appendLine(line)
        }
    }
    flush()
    return out
}

fun saveBlocks(text: String, home: File) {
    Regex("<file name=\"([^\"]+)\">\\n?(.*?)</file>", RegexOption.DOT_MATCHES_ALL).findAll(text).forEach {
        val name = File(it.groupValues[1]).name
        runCatching {
            val file = File(home, name)
            if (file.exists()) file.copyTo(File(home, "$name.bak"), overwrite = true)
            file.writeText(unfence(it.groupValues[2]))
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
    var open by remember { mutableStateOf(false) }
    if (text.startsWith("<think>")) {
        TextButton({ open = !open }) { Text(if ("</think>" in text) "Размышления" else "Думаю…") }
        if (open) Text(text.removePrefix("<think>").substringBefore("</think>").trim(), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    segments(answer(text)).forEach { (name, code) ->
        if (name == null) {
            SelectionContainer { Text(code.trim(), color = MaterialTheme.colorScheme.onSurface) }
        } else {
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
