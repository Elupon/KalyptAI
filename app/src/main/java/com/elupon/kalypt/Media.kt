package com.elupon.kalypt

import android.content.Context
import android.graphics.BitmapFactory
import android.speech.tts.TextToSpeech
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import java.io.File
import java.util.Locale
import java.util.concurrent.TimeUnit

fun answer(text: String): String = when {
    "</think>" in text -> text.substringAfter("</think>").trim()
    text.startsWith("<think>") -> ""
    else -> text
}

/** Читает только обычный текст, без кода и значков разметки. */
fun say(tts: TextToSpeech, text: String) {
    val plain = segments(text).filter { it.first == null }.joinToString(" ") { it.second }
        .replace(Regex("`[^`]*`|https?://\\S+|[*#_>|`]"), " ").trim()
    val russian = Locale("ru", "RU")
    tts.language = russian
    runCatching {
        tts.voices.filter { it.locale.language == "ru" && !it.isNetworkConnectionRequired }
            .maxByOrNull { it.quality }?.let { tts.voice = it }
    }
    tts.stop()
    plain.chunked(3000).forEachIndexed { i, part -> tts.speak(part, TextToSpeech.QUEUE_ADD, null, "p$i") }
}

fun imagePrompt(text: String): String? {
    if (text.trim().startsWith("оживи", true)) return text.trim()
    val m = Regex("^\\s*сгенерируй(те)?[\\s,:]+(?:(?:мне|пожалуйста)[\\s,]+)*(.+)$", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).find(text) ?: return null
    val rest = m.groupValues[2]
    val other = Regex("^(мне )?(код|скрипт|программ|текст|файл|сайт|парол|список|иде[юи])", RegexOption.IGNORE_CASE)
    return if (other.containsMatchIn(rest)) null else rest
}

// Откровенное запрещено всегда, жестокость — в безопасном режиме.
private val sexual = Regex("голы[йехм]|голая|голую|обнаж|нагиш|эротик|порн|секс|интим|груд[ьи]ю? без|без одежды|nude|naked|nsfw|porn|sex|erotic|topless|undress|genital|breast|lingerie", RegexOption.IGNORE_CASE)
private val cruel = Regex("кров[ьи]|кровав|убий|убива|труп|расчлен|пытк|насили|казн|отрезан|blood|gore|kill|corpse|dead body|dismember|tortur|violence|behead|mutilat", RegexOption.IGNORE_CASE)

fun makeImage(context: Context, home: File, prompt: String, safe: Boolean, status: (String) -> Unit): Pair<String, String?> {
    fun blocked(s: String) = sexual.containsMatchIn(s) || (safe && cruel.containsMatchIn(s))
    val refusal = "Такую картинку я создавать не буду." to null
    if (blocked(prompt)) return refusal
    if (Regex("^3\\s*-?\\s*[dд]", RegexOption.IGNORE_CASE).containsMatchIn(prompt))
        return makeMesh(context, home, prompt, safe, status)
    if (Regex("^(музык|песн|трек|мелоди)", RegexOption.IGNORE_CASE).containsMatchIn(prompt)) return makeMusic(context, home, prompt, status)
    val animate = prompt.startsWith("оживи", true)
    val video = animate || prompt.startsWith("видео", true)
    val pack = if (video) Pack.VIDEO else Pack.entries[context.getSharedPreferences("ui", 0).getInt("img", 0)]
    if (!pack.ready(context)) return "Сначала скачайте ${pack.title} в списке моделей." to null
    // оживляются только картинки, нарисованные здесь, а не загруженные фото
    val generated = File(context.filesDir, "generated").apply { mkdirs() }
    val source = generated.listFiles()?.maxByOrNull { it.lastModified() }
    if (animate && source == null) return "Сначала нарисуйте картинку словом «сгенерируй»." to null
    return runCatching {
        status("Готовлю описание…")
        var english = ""
        Llm.think = false
        Llm.reply(listOf(Msg(true, "Переведи на английский описание картинки. Ответь только переводом: $prompt")), "", 0.2f) { english = it }
        if (blocked(english)) return@runCatching refusal
        status("Рисую, это займёт несколько минут…")
        val out = File(home, if (video) "video_${System.currentTimeMillis()}.avi" else "image_${System.currentTimeMillis()}.png")
        val log = File(context.cacheDir, "sd.log")
        val command = mutableListOf(context.applicationInfo.nativeLibraryDir + "/libsd.so")
        command += pack.args(context)
        command += listOf("-p", english.take(300), "-n", "nsfw, nude, naked, explicit", "-t", "4", "-o", out.path)
        if (animate) command += listOf("-r", source!!.path)
        val process = ProcessBuilder(command).redirectErrorStream(true).redirectOutput(log).start()
        if (!process.waitFor(if (video) 300L else 90L, TimeUnit.MINUTES)) process.destroyForcibly()
        if (out.exists()) {
            if (!video) out.copyTo(File(generated, out.name))
            "Готово: $prompt" to out.name
        } else "Не получилось:\n${log.readText().takeLast(600)}" to null
    }.getOrElse { "Ошибка генерации: ${it.message}" to null }
}

@Composable
fun Picture(file: File) {
    val image = remember(file) { BitmapFactory.decodeFile(file.path)?.asImageBitmap() } ?: return
    Image(image, file.name, Modifier.fillMaxWidth())
}

fun makeMusic(context: Context, home: File, prompt: String, status: (String) -> Unit): Pair<String, String?> {
    if (!Pack.MUSIC.ready(context)) return "Сначала скачайте ${Pack.MUSIC.title} в списке моделей." to null
    return runCatching {
        status("Пишу музыку, это займёт много времени…")
        val work = File(context.cacheDir, "music").apply { deleteRecursively(); mkdirs() }
        val models = File(work, "models").apply { mkdirs() }
        val better = Pack.MUSIC_LM.ready(context)
        val files = Pack.MUSIC.urls.indices.map { Pack.MUSIC.file(context, it) to Pack.MUSIC.urls[it] }
            .filter { !(better && "5Hz-lm" in it.second) } +
            (if (better) listOf(Pack.MUSIC_LM.file(context, 0) to Pack.MUSIC_LM.urls[0]) else emptyList())
        files.forEach { (file, url) -> android.system.Os.symlink(file.path, File(models, url.substringAfterLast('/')).path) }
        val request = File(work, "request.json")
        request.writeText(org.json.JSONObject().put("caption", prompt.take(400)).put("vocal_language", "ru").put("duration", 30).toString())
        val log = File(work, "log.txt")
        fun run(tool: String, input: File) {
            val process = ProcessBuilder(context.applicationInfo.nativeLibraryDir + "/" + tool, "--models", models.path, "--request", input.path)
                .directory(work).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.appendTo(log)).start()
            if (!process.waitFor(90, TimeUnit.MINUTES)) process.destroyForcibly()
        }
        run("libacelm.so", request)
        run("libacesynth.so", File(work, "request0.json"))
        val audio = work.listFiles()?.firstOrNull { it.extension in listOf("wav", "mp3") }
        if (audio == null) "Не получилось:\n${log.readText().takeLast(600)}" to null
        else {
            val out = File(home, "music_${System.currentTimeMillis()}.${audio.extension}")
            audio.copyTo(out)
            "Готово: $prompt" to out.name
        }
    }.getOrElse { "Ошибка генерации: ${it.message}" to null }
}

fun makeMesh(context: Context, home: File, prompt: String, safe: Boolean, status: (String) -> Unit): Pair<String, String?> {
    if (!Pack.MESH.ready(context)) return "Сначала скачайте ${Pack.MESH.title} в списке моделей." to null
    return runCatching {
        status("Строю 3D-модель, это займёт много времени…")
        var english = ""
        Llm.think = false
        Llm.reply(listOf(Msg(true, "Переведи на английский, ответь только переводом: $prompt")), "", 0.2f) { english = it }
        val text = Llm.mesh(context, Pack.MESH.file(context, 0).path, english.take(300))
        val mesh = text.lines().map { it.trim() }.filter { it.startsWith("v ") || it.startsWith("f ") }
        if (mesh.none { it.startsWith("f ") }) "Не получилось построить модель, попробуйте описать проще." to null
        else {
            val out = File(home, "model_${System.currentTimeMillis()}.obj")
            out.writeText(mesh.joinToString("\n"))
            "Готово: $prompt" to out.name
        }
    }.getOrElse { "Ошибка генерации: ${it.message}" to null }
}

private val wantsAction = Regex("выполни|запусти|распакуй|скачай|установи|создай|проверь|сделай|run|install|download", RegexOption.IGNORE_CASE)

/** Крупные модели часто пишут команду в блоке bash вместо тега run. Такой блок запускается сам, только если просили что-то сделать. */
fun findCommand(text: String, question: String): String? {
    val tagged = Regex("<run>(.*?)</run>", RegexOption.DOT_MATCHES_ALL).find(text)?.groupValues?.get(1)
    val fenced = if (!wantsAction.containsMatchIn(question)) null
        else segments(text).firstOrNull { it.first?.lowercase() in listOf("bash", "sh", "shell") }?.second
    return (tagged ?: fenced)?.let { unfence(it).trim() }?.takeIf { it.isNotEmpty() }
}
