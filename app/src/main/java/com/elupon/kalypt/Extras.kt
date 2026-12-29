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
import android.graphics.BitmapFactory
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import com.googlecode.tesseract.android.TessBaseAPI
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.RecognitionListener
import org.vosk.android.SpeechService
import java.util.concurrent.TimeUnit

fun fileData(context: Context, file: File): String = runCatching {
    if (file.extension.lowercase() in listOf("jpg", "jpeg", "png", "webp", "bmp")) return@runCatching seeImage(context, file)
    val ext = file.extension.lowercase()
    if (ext in listOf("docx", "pptx", "xlsx", "odt", "odp", "ods")) return@runCatching "Документ ${file.name}, его текст:\n${officeText(file).take(6000)}\n\n"
    if (ext == "pdf") return@runCatching "Документ ${file.name} (первые страницы):\n${pdfText(context, file).take(6000)}\n\n"
    if (ext in listOf("zip", "apk", "jar")) return@runCatching "Архив ${file.name}, внутри:\n" +
        java.util.zip.ZipFile(file).use { z -> z.entries().toList().asSequence().take(100).joinToString("\n") { it.name } } + "\n"
    val text = file.bufferedReader().use { r ->
        val buf = CharArray(6001); var n = 0
        while (n < buf.size) { val k = r.read(buf, n, buf.size - n); if (k < 0) break; n += k }
        String(buf, 0, n)
    }
    when {
        '\u0000' in text || '\uFFFD' in text -> "Прикреплён двоичный файл ${file.name}. Его содержимое тебе недоступно.\n"
        text.length > 6000 -> "Начало файла ${file.name} (файл обрезан, не переписывай его):\n${text.take(6000)}\n\n"
        else -> "Файл ${file.name}:\n$text\n\nЕсли просят изменить файл, верни его ПОЛНОСТЬЮ в виде <file name=\"${file.name}\">новое содержимое</file>.\n"
    }
}.getOrDefault("Прикреплённый файл прочитать не удалось.\n")

private fun seeImage(context: Context, file: File): String {
    val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, size)
    val options = BitmapFactory.Options().apply { inSampleSize = (maxOf(size.outWidth, size.outHeight) / 1600).coerceAtLeast(1) }
    val bitmap = BitmapFactory.decodeFile(file.path, options)!!
    val labels = Tasks.await(ImageLabeling.getClient(ImageLabelerOptions.DEFAULT_OPTIONS).process(InputImage.fromBitmap(bitmap, 0)))
        .take(8).joinToString { "${it.text} ${(it.confidence * 100).toInt()}%" }
    val text = ocr(context, bitmap)
    val seen = describe(context, file)
    if (seen.isNotBlank()) return "Пользователь прикрепил картинку. Её описание от модели зрения: $seen\nРаспознанный текст:\n$text\n\n"
    return "Пользователь прикрепил картинку. Саму картинку ты не видишь, есть только результат анализа. " +
        "Объекты (по-английски, могут быть ошибки): $labels.\nРаспознанный текст:\n$text\n\n"
}

private fun officeText(file: File): String = java.util.zip.ZipFile(file).use { zip ->
    val wanted = Regex("word/document\\.xml|ppt/slides/slide\\d+\\.xml|xl/sharedStrings\\.xml|content\\.xml")
    zip.entries().toList().asSequence().filter { wanted.matches(it.name) }
        .sortedBy { it.name.filter(Char::isDigit).toIntOrNull() ?: 0 }
        .joinToString("\n---\n") { e ->
            val xml = zip.getInputStream(e).bufferedReader().use { it.readText() }
                .replace(Regex("</(w:p|a:p|text:p|si)>"), "\n").replace(Regex("<[^>]+>"), "")
            android.text.Html.fromHtml(xml.replace("\n", "<br>"), 0).toString().trim()
        }
}

private fun pdfText(context: Context, file: File): String {
    val fd = android.os.ParcelFileDescriptor.open(file, android.os.ParcelFileDescriptor.MODE_READ_ONLY)
    return android.graphics.pdf.PdfRenderer(fd).use { pdf ->
        (0 until minOf(pdf.pageCount, 4)).joinToString("\n") { i ->
            pdf.openPage(i).use { page ->
                val bitmap = android.graphics.Bitmap.createBitmap(page.width * 2, page.height * 2, android.graphics.Bitmap.Config.ARGB_8888)
                bitmap.eraseColor(android.graphics.Color.WHITE)
                page.render(bitmap, null, null, android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                ocr(context, bitmap)
            }
        }
    }
}

private fun ocr(context: Context, bitmap: android.graphics.Bitmap): String {
    val data = File(context.filesDir, "ocr")
    File(data, "tessdata").mkdirs()
    listOf("rus", "eng").forEach { lang ->
        val out = File(data, "tessdata/$lang.traineddata")
        if (!out.exists()) context.assets.open("tessdata/$lang.traineddata").use { i -> out.outputStream().use { i.copyTo(it) } }
    }
    val tess = TessBaseAPI()
    val text = if (tess.init(data.path, "rus+eng")) { tess.setImage(bitmap); tess.utF8Text.orEmpty().take(2000) } else ""
    tess.recycle()
    return text
}

class Voice(private val context: Context) {
    private var model: Model? = null
    private var service: SpeechService? = null

    suspend fun start(partial: (String) -> Unit, done: (String) -> Unit): Boolean = runCatching {
        val m = model ?: withContext(Dispatchers.IO) {
            val dir = File(context.filesDir, "vosk")
            val ok = File(dir, "ok")
            if (!ok.exists()) {
                java.util.zip.ZipInputStream(context.assets.open("vosk.zip")).use { zip ->
                    while (true) {
                        val e = zip.nextEntry ?: break
                        val out = File(dir, e.name.substringAfter('/'))
                        require(out.canonicalPath.startsWith(dir.canonicalPath))
                        if (e.isDirectory) out.mkdirs() else { out.parentFile!!.mkdirs(); out.outputStream().use { zip.copyTo(it) } }
                    }
                }
                ok.createNewFile()
            }
            Model(dir.path)
        }.also { model = it }
        stop()
        fun field(json: String?, key: String) = JSONObject(json ?: "{}").optString(key)
        service = SpeechService(Recognizer(m, 16000f), 16000f).also {
            it.startListening(object : RecognitionListener {
                override fun onPartialResult(h: String?) { field(h, "partial").let { t -> if (t.isNotBlank()) partial(t) } }
                override fun onResult(h: String?) { val t = field(h, "text"); if (t.isNotBlank()) { stop(); done(t) } }
                override fun onFinalResult(h: String?) {}
                override fun onError(e: Exception?) { stop(); done("") }
                override fun onTimeout() { stop(); done("") }
            })
        }
    }.isSuccess

    fun stop() { service?.let { it.stop(); it.shutdown() }; service = null }
}

object Linux {
    private const val URL = "https://dl-cdn.alpinelinux.org/alpine/v3.21/releases/aarch64/alpine-minirootfs-3.21.3-aarch64.tar.gz"
    private fun root(c: Context) = File(c.filesDir, "alpine")
    fun installed(c: Context) = File(root(c), ".ok").exists()

    fun install(c: Context) {
        val tar = File(c.cacheDir, "alpine.tar.gz")
        java.net.URL(URL).openStream().use { i -> tar.outputStream().use { i.copyTo(it) } }
        val root = root(c).apply { mkdirs() }
        check(ProcessBuilder("/system/bin/tar", "-xzf", tar.path, "-C", root.path).start().waitFor() == 0)
        File(root, "etc/resolv.conf").writeText("nameserver 1.1.1.1\nnameserver 8.8.8.8\n")
        File(root, ".ok").createNewFile()
        tar.delete()
    }

    fun run(c: Context, home: File, command: String): String = runCatching {
        if (!installed(c)) return@runCatching "Сначала установите Linux в настройках."
        val native = c.applicationInfo.nativeLibraryDir
        val libs = File(c.filesDir, "lib").apply { mkdirs() }
        val link = File(libs, "libtalloc.so.2")
        link.delete()
        android.system.Os.symlink("$native/libtalloc.so", link.path)
        val log = File(c.cacheDir, "run.log")
        val builder = ProcessBuilder("$native/libproot.so", "--kill-on-exit", "--link2symlink", "-0", "-r", root(c).path,
            "-b", "/dev", "-b", "/proc", "-b", "/sys", "-b", "${home.path}:/root/project", "-w", "/root/project",
            "/bin/sh", "-c", command).redirectErrorStream(true).redirectOutput(log)
        builder.environment().apply {
            put("LD_LIBRARY_PATH", "${libs.path}:$native")
            put("PROOT_LOADER", "$native/libproot-loader.so")
            put("PROOT_TMP_DIR", c.cacheDir.path)
            put("PATH", "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin")
            put("HOME", "/root")
        }
        val process = builder.start()
        val finished = process.waitFor(180, TimeUnit.SECONDS)
        if (!finished) process.destroyForcibly()
        log.readText().takeLast(3000) + if (finished) "\n[код ${process.exitValue()}]" else "\n[остановлено по таймауту]"
    }.getOrElse { "Ошибка: ${it.message}" }
}

@Composable
fun LinuxSetup() {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf(if (Linux.installed(context)) "Linux Alpine установлен" else "") }
    var loading by remember { mutableStateOf(false) }
    if (loading) LoadingIndicator()
    if (state.isNotEmpty()) Text(state, color = MaterialTheme.colorScheme.onSurface)
    if (!Linux.installed(context)) Button(enabled = !loading, onClick = {
        loading = true
        scope.launch(Dispatchers.IO) {
            state = runCatching { Linux.install(context); "Linux Alpine установлен" }.getOrElse { "Ошибка: ${it.message}" }
            loading = false
        }
    }) { Text("Скачать Linux (Alpine)") }
}

@Composable
fun Terminal(home: File, modifier: Modifier, done: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var command by remember { mutableStateOf("") }
    var output by remember { mutableStateOf("Папка проекта: /root/project\n") }
    var busy by remember { mutableStateOf(false) }
    val color = MaterialTheme.colorScheme.onSurface
    Column(modifier.padding(12.dp)) {
        SelectionContainer(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState(), reverseScrolling = true)) {
            Text(output, color = color, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
        }
        OutlinedTextField(command, { command = it }, Modifier.fillMaxWidth(), label = { Text("Команда") })
        Button(enabled = !busy && command.isNotBlank(), onClick = {
            val line = command; command = ""; busy = true
            scope.launch(Dispatchers.IO) {
                output = (output + "$ $line\n" + Linux.run(context, home, line) + "\n").takeLast(8000)
                busy = false; withContext(Dispatchers.Main) { done() }
            }
        }) { Text(if (busy) "Выполняется…" else "Выполнить") }
    }
}

/** Команда от модели выполняется только после нажатия пользователя. */
@Composable
fun RunButton(m: Msg, home: File, send: (String) -> Unit) {
    val command = Regex("<run>(.*?)</run>|```(?:sh|bash)\\n(.*?)```", RegexOption.DOT_MATCHES_ALL).find(answer(m.text))
        ?.let { it.groupValues[1].ifEmpty { it.groupValues[2] } }?.trim() ?: return
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var result by remember(command) { mutableStateOf<String?>(null) }
    var busy by remember(command) { mutableStateOf(false) }
    FilledTonalButton(enabled = !busy, onClick = {
        busy = true
        scope.launch(Dispatchers.IO) { result = Linux.run(context, home, command); busy = false }
    }) { Text(if (busy) "Выполняется…" else "Выполнить: ${command.take(40)}") }
    result?.let {
        Text(it.takeLast(600), color = MaterialTheme.colorScheme.onSurface)
        TextButton({ send("Результат команды:\n${it.takeLast(1500)}\nЧто дальше?") }) { Text("Передать результат ИИ") }
    }
}
