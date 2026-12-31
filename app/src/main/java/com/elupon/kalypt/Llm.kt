package com.elupon.kalypt

import android.content.Context
import java.io.ByteArrayOutputStream
import java.io.File

fun interface TokenCallback { fun emit(bytes: ByteArray) }
data class Msg(val user: Boolean, val text: String, val file: String = "", val data: String = "", val files: List<String> = emptyList())

object Llm {
    init { System.loadLibrary("kalypt") }
    private external fun load(path: String, threads: Int): Boolean
    private external fun generate(prompt: ByteArray, temp: Float, callback: TokenCallback): Int
    external fun stop()

    var think = false
    private var kind = Kind.BASE
    private val system get() = "Ты ${kind.title} — локальная нейросеть приложения Kalypt AI, созданного ELUPON. " +
        "Ты не Qwen. Если спрашивают, кто ты, отвечай, что ты ${kind.title} от ELUPON. " +
        "Отвечай на языке пользователя. Код всегда пиши в блоках ``` с названием языка."
    private val identityRu = Regex(
        "^\\W*((а )?(кто ты( такой| такая)?|ты кто( такой)?|как тебя зовут|ты (qwen|квен)|" +
        "(что|какая) ты( за)? (модель|нейросеть)|ты что за (модель|нейросеть)))\\W*$", RegexOption.IGNORE_CASE)
    private val identityEn = Regex(
        "^\\W*(who are you|what are you|what model are you|are you qwen|what is your name)\\W*$", RegexOption.IGNORE_CASE)

    /** Base копируется из APK, остальные модели скачиваются. */
    fun prepare(context: Context, selected: Kind, progress: (Float) -> Unit): Boolean {
        val model = selected.path(context)
        if (!model.exists()) {
            if (selected != Kind.BASE) return false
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
        kind = selected
        val threads = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 4)
        return load(model.absolutePath, threads)
    }

    /** Временно загружает LLaMA-Mesh, затем возвращает чатовую модель. */
    fun mesh(context: Context, path: String, request: String): String {
        val back = kind
        val bytes = ByteArrayOutputStream()
        try {
            check(load(path, 4)) { "модель не загрузилась, не хватает памяти" }
            val prompt = "<|start_header_id|>user<|end_header_id|>\n\nCreate a 3D model of: $request<|eot_id|><|start_header_id|>assistant<|end_header_id|>\n\n"
            generate(prompt.toByteArray(), 0.9f) { bytes.write(it) }
        } finally {
            prepare(context, back) {}
        }
        return bytes.toString("UTF-8")
    }

    fun reply(history: List<Msg>, extra: String, temp: Float, onText: (String) -> Unit) {
        val question = history.last().text.trim()
        if (identityRu.matches(question)) return onText("Я ${kind.title} — нейросеть приложения Kalypt AI от ELUPON. Я не Qwen, я Kalypt.")
        if (identityEn.matches(question)) return onText("I am ${kind.title}, the model of Kalypt AI by ELUPON. I am not Qwen.")
        var from = 0
        while (true) {
            val prompt = buildString {
                append("<|im_start|>system\n$system $extra<|im_end|>\n")
                history.drop(from).forEach {
                    val role = if (it.user) "user" else "assistant"
                    append("<|im_start|>$role\n${(if (!it.user) answer(it.text) else if (it.data.isEmpty()) it.text else it.data + "\nВопрос пользователя (ответь на него, используя данные выше): " + it.text).replace("<|", "< |")}<|im_end|>\n")
                }
                // пустой блок think отключает режим размышлений
                append(if (kind == Kind.CODER) "<|im_start|>assistant\n" else "<|im_start|>assistant\n<think>\n" + if (think) "" else "\n</think>\n\n")
            }
            val bytes = ByteArrayOutputStream()
            val code = generate(prompt.toByteArray(), temp) { bytes.write(it); onText((if (think && kind != Kind.CODER) "<think>\n" else "") + bytes.toString("UTF-8")) }
            if (code == 0) {
                val out = bytes.toString("UTF-8")
                // размышление не уложилось в лимит: отвечаем отдельно, чтобы ответ был всегда
                if (think && kind != Kind.CODER && "</think>" !in out) {
                    think = false
                    reply(history, extra, temp) { onText("<think>\n$out\n</think>\n$it") }
                    think = true
                }
                return
            }
            if (code == 1 && from + 2 < history.size) { from += 2; continue }
            return onText(if (code == 1) "Сообщение слишком длинное. Сократите его." else "Ошибка генерации. Начните новый чат.")
        }
    }
}
