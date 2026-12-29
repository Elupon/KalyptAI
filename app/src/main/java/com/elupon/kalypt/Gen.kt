package com.elupon.kalypt

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

private const val HF = "https://huggingface.co/"
private const val ACE = "Serveurperso/ACE-Step-1.5-GGUF/resolve/main/"
private const val T5 = "city96/t5-v1_1-xxl-encoder-gguf/resolve/main/t5-v1_1-xxl-encoder-Q4_K_M.gguf"

// Первые три пакета — модели картинок, их порядок сохраняется в настройках.
enum class Pack(val title: String, val info: String, val urls: List<String>) {
    BASE("Kalypt Dremir-Image Base", "Скачивается выше", emptyList()),
    PLUS("Kalypt Dremir-Image Plus", "Около 2,6 ГБ, 768×768", listOf("mzwing/SDXL-Lightning-GGUF/resolve/main/sdxl_lightning_4step.q4_0.gguf")),
    ULTIMATE("Kalypt Dremir-Image Ultimate", "Около 9 ГБ. Запустится не на каждом смартфоне: нужно от 16 ГБ ОЗУ.", listOf(
        "leejet/FLUX.1-schnell-gguf/resolve/main/flux1-schnell-q3_k.gguf", "second-state/FLUX.1-schnell-GGUF/resolve/main/ae.safetensors",
        "comfyanonymous/flux_text_encoders/resolve/main/clip_l.safetensors", T5)),
    VIDEO("Kalypt Dremir-Video 1", "Около 5 ГБ. Запустится не везде, одно видео может делаться часами.", listOf(
        "calcuis/wan-1.3b-gguf/resolve/main/wan2.1-v3-vace-1.3b-q4_0.gguf",
        "Comfy-Org/Wan_2.1_ComfyUI_repackaged/resolve/main/split_files/vae/wan_2.1_vae.safetensors",
        "city96/umt5-xxl-encoder-gguf/resolve/main/umt5-xxl-encoder-Q4_K_M.gguf")),
    MUSIC("Kalypt Dremir-Audio", "Музыка: ACE-Step 1.5 и LM 0.6B, около 4,2 ГБ. Нужно много памяти.", listOf(
        ACE + "acestep-5Hz-lm-0.6B-Q8_0.gguf", ACE + "Qwen3-Embedding-0.6B-Q8_0.gguf",
        ACE + "acestep-v15-turbo-Q8_0.gguf", ACE + "vae-BF16.gguf")),
    MUSIC_LM("Kalypt Dremir-Audio LM 1.7B", "Дополнение для качества, около 1,9 ГБ", listOf(ACE + "acestep-5Hz-lm-1.7B-Q8_0.gguf")),
    MESH("Kalypt Dremir-3D", "3D-модель по описанию (LLaMA-Mesh), около 5 ГБ", listOf(
        "bartowski/LLaMA-Mesh-GGUF/resolve/main/LLaMA-Mesh-Q4_K_M.gguf")),
    VISION("Kalypt Vision", "Распознавание картинок, около 0,8 ГБ", listOf(
        "unsloth/Qwen3.5-0.8B-GGUF/resolve/main/Qwen3.5-0.8B-Q4_K_M.gguf", "unsloth/Qwen3.5-0.8B-GGUF/resolve/main/mmproj-F16.gguf"));

    fun file(c: Context, i: Int) = File(File(c.filesDir, "packs").apply { mkdirs() }, "${name}_${urls[i].substringAfterLast('/')}")
    fun ready(c: Context) = if (this == BASE) Kind.IMAGE.path(c).exists() else urls.indices.all { file(c, it).exists() }

    fun args(c: Context): List<String> {
        fun f(i: Int) = file(c, i).path
        fun opts(s: String) = s.split(" ")
        return when (this) {
            BASE -> listOf("-m", Kind.IMAGE.path(c).path) + opts("--sampling-method lcm --steps 6 --cfg-scale 1.5 -W 384 -H 384")
            PLUS -> listOf("-m", f(0)) + opts("--sampling-method euler --scheduler sgm_uniform --steps 4 --cfg-scale 1 -W 768 -H 768 --vae-tiling")
            ULTIMATE -> listOf("--diffusion-model", f(0), "--vae", f(1), "--clip_l", f(2), "--t5xxl", f(3)) +
                opts("--sampling-method euler --steps 4 --cfg-scale 1 -W 512 -H 512 --vae-tiling")
            VIDEO -> listOf("-M", "vid_gen", "--diffusion-model", f(0), "--vae", f(1), "--t5xxl", f(2)) +
                opts("--sampling-method euler --steps 20 --cfg-scale 6 --flow-shift 3 -W 480 -H 272 --video-frames 17 --vae-tiling")
            else -> emptyList()
        }
    }
}

fun describe(context: Context, image: File): String {
    val pack = Pack.VISION
    if (!pack.ready(context)) return ""
    return runCatching {
        val out = File(context.cacheDir, "vision.txt")
        val process = ProcessBuilder(context.applicationInfo.nativeLibraryDir + "/libmtmdcli.so",
            "-m", pack.file(context, 0).path, "--mmproj", pack.file(context, 1).path, "--image", image.path,
            "-p", "Подробно опиши, что на картинке.", "-n", "250", "-t", "4")
            .redirectOutput(out).redirectError(File(context.cacheDir, "vision.log")).start()
        if (!process.waitFor(5, TimeUnit.MINUTES)) process.destroyForcibly()
        out.readText().substringAfter("</think>").trim().take(2000)
    }.getOrDefault("")
}

@Composable
fun Packs() {
    val c = LocalContext.current.applicationContext
    val prefs = remember { c.getSharedPreferences("ui", 0) }
    var chosen by remember { mutableIntStateOf(prefs.getInt("img", 0)) }
    var state by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { File(c.filesDir, "packs/VIDEO_wan2.1-vace-1.3b-q4_0.gguf").delete() }
    Text("Картинки, видео, музыка и зрение", color = MaterialTheme.colorScheme.onBackground, style = MaterialTheme.typography.titleLarge)
    Pack.entries.forEach { pack ->
        val ready = state.length >= 0 && pack.ready(c)
        val image = pack.ordinal < 3
        ElevatedCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text(pack.title + if (image && chosen == pack.ordinal) " ✓" else "", style = MaterialTheme.typography.titleMedium)
                Text(pack.info)
                if (pack != Pack.BASE || ready) Button(enabled = !loading && (!ready || image), onClick = {
                    if (ready) { chosen = pack.ordinal; prefs.edit().putInt("img", chosen).apply() } else {
                        loading = true
                        thread {
                            state = runCatching {
                                pack.urls.forEachIndexed { i, url ->
                                    if (!pack.file(c, i).exists()) download(pack.file(c, i), HF + url) { state = "${pack.title}, файл ${i + 1}: $it%" }
                                }
                                "Готово"
                            }.getOrElse { "Ошибка: ${it.message}" }
                            loading = false
                        }
                    }
                }) { Text(if (!ready) "Скачать" else if (image) "Выбрать" else "Готова") }
            }
        }
    }
    Text(state, color = MaterialTheme.colorScheme.onBackground)
}

/** Переключает скачанные модели картинок прямо из чата. */
@Composable
fun ImageChip() {
    val c = LocalContext.current.applicationContext
    val prefs = remember { c.getSharedPreferences("ui", 0) }
    var chosen by remember { mutableIntStateOf(prefs.getInt("img", 0)) }
    AssistChip({
        val ready = Pack.entries.take(3).filter { it.ready(c) }.map { it.ordinal }
        chosen = ready.firstOrNull { it > chosen } ?: ready.firstOrNull() ?: 0
        prefs.edit().putInt("img", chosen).apply()
    }, { Text("Фото: " + Pack.entries[chosen].title.substringAfterLast(' ')) })
}
