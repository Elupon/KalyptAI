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
    val m = Regex("^\\s*сгенерируй(те)?[\\s,:]+(.+)$", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).find(text) ?: return null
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
