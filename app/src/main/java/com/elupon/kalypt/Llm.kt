package com.elupon.kalypt

import android.content.Context
import java.io.ByteArrayOutputStream
import java.io.File

fun interface TokenCallback { fun emit(bytes: ByteArray) }
data class Msg(val user: Boolean, val text: String, val file: String = "", val data: String = "")

object Llm {
    init { System.loadLibrary("kalypt") }
    private external fun load(path: String, threads: Int): Boolean
    private external fun generate(prompt: ByteArray, temp: Float, callback: TokenCallback): Int
    external fun stop()

    private const val SYSTEM = "Ты Kalypt 1 Base — локальная нейросеть приложения Kalypt AI, созданного ELUPON. " +
        "Ты не Qwen. Если спрашивают, кто ты или какая ты модель, отвечай, что ты Kalypt 1 Base от ELUPON. " +
        "Отвечай на языке пользователя, по делу и дружелюбно."
    private const val IDENTITY = "Я Kalypt 1 Base — нейросеть приложения Kalypt AI от ELUPON. Я не Qwen, я Kalypt."
    private val identityRu = Regex(
        "^\\W*((а )?(кто ты( такой| такая)?|ты кто( такой)?|как тебя зовут|ты (qwen|квен)|" +
        "(что|какая) ты( за)? (модель|нейросеть)|ты что за (модель|нейросеть)))\\W*$", RegexOption.IGNORE_CASE)
    private val identityEn = Regex(
        "^\\W*(who are you|what are you|what model are you|are you qwen|what is your name)\\W*$", RegexOption.IGNORE_CASE)

    /** Копирует модель из APK при первом запуске и загружает её. */
    fun prepare(context: Context, progress: (Float) -> Unit): Boolean {
        val model = File(context.filesDir, "kalypt-1-base.gguf")
        if (!model.exists()) {
            val parts = context.assets.list("model")?.sorted().orEmpty()
            if (parts.isEmpty()) return false
            val tmp = File(context.filesDir, "model.tmp")
            tmp.outputStream().use { out ->
                parts.forEachIndexed { i, name ->
                    context.assets.open("model/$name").use { it.copyTo(out, 1 shl 20) }
                    progress((i + 1f) / parts.size)
                }
            }
            if (!tmp.renameTo(model)) return false
        }
        val threads = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 4)
        return load(model.absolutePath, threads)
    }

    fun reply(history: List<Msg>, extra: String, temp: Float, onText: (String) -> Unit) {
        val question = history.last().text.trim()
        if (identityRu.matches(question)) return onText(IDENTITY)
        if (identityEn.matches(question)) return onText("I am Kalypt 1 Base, the model of Kalypt AI by ELUPON. I am not Qwen.")
        var from = 0
        while (true) {
            val prompt = buildString {
                append("<|im_start|>system\n$SYSTEM $extra<|im_end|>\n")
                history.drop(from).forEach {
                    val role = if (it.user) "user" else "assistant"
                    append("<|im_start|>$role\n${(it.data + it.text).replace("<|", "< |")}<|im_end|>\n")
                }
                // пустой блок think отключает режим размышлений
                append("<|im_start|>assistant\n<think>\n\n</think>\n\n")
            }
            val bytes = ByteArrayOutputStream()
            val code = generate(prompt.toByteArray(), temp) { bytes.write(it); onText(bytes.toString("UTF-8")) }
            if (code == 0) return
            if (code == 1 && from + 2 < history.size) { from += 2; continue }
            return onText(if (code == 1) "Сообщение слишком длинное. Сократите его." else "Ошибка генерации. Начните новый чат.")
        }
    }
}
