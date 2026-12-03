package sk.alexia.ai

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject
import java.io.File

/**
 * LoRA adaptéry – malé doplnky k modelu (štýl, postava, oblečenie…), v troch kategóriách:
 * obrazky (FLUX, Z-Image, SD), videa (Wan) a chat (jazykový model, GGUF).
 * Súbory sú v Dokumenty/Alexia AI/LoRA/<kategória>, výber a sila sa ukladajú.
 * LoRA musí byť pre rovnaký základný model (FLUX LoRA k FLUX, Wan 2.2 LoRA k Wan 2.2, Qwen LoRA ku Qwen…).
 */
object Lory {
    val KATEGORIE = listOf("obrazky", "videa", "chat")
    private val PRIPONY = mapOf("obrazky" to setOf("safetensors", "gguf", "ckpt", "pt"), "videa" to setOf("safetensors", "gguf"), "chat" to setOf("gguf"))
    fun pripony(k: String) = PRIPONY[k] ?: setOf("safetensors", "gguf")

    /** zmena výberu → prekreslenie UI */
    var verzia by mutableIntStateOf(0)
        private set

    fun priecinok(k: String) = File(File(Platforma.alexia, "LoRA"), when (k) { "obrazky" -> "Obrazky"; "videa" -> "Videa"; else -> "Chat" }).apply { mkdirs() }

    fun subory(k: String): List<File> = priecinok(k).listFiles { f -> f.isFile && f.extension.lowercase() in pripony(k) }
        ?.sortedBy { it.name.lowercase() } ?: emptyList()

    // výber: kategória → meno súboru → sila (len zapnuté)
    private val subor get() = File(Platforma.priecinok, "lory.json")
    private val vyber: MutableMap<String, MutableMap<String, Float>> by lazy {
        val m = KATEGORIE.associateWith { mutableMapOf<String, Float>() }.toMutableMap()
        runCatching {
            val j = JSONObject(subor.readText())
            KATEGORIE.forEach { k -> j.optJSONObject(k)?.let { o -> o.keys().forEach { n -> m[k]!![n] = o.getDouble(n).toFloat() } } }
        }
        m
    }
    private val sily = mutableMapOf<String, Float>()   // sila aj pre vypnuté (aby sa nestratila)

    private fun uloz() {
        runCatching { subor.writeText(JSONObject().apply { vyber.forEach { (k, m) -> put(k, JSONObject(m.mapValues { it.value.toDouble() })) } }.toString()) }
        verzia++
    }

    fun zapnuta(k: String, meno: String) = vyber[k]?.containsKey(meno) == true
    fun sila(k: String, meno: String) = vyber[k]?.get(meno) ?: sily["$k/$meno"] ?: 1f

    fun prepni(k: String, meno: String, zapnut: Boolean) {
        val m = vyber[k] ?: return
        if (zapnut) m[meno] = sily["$k/$meno"] ?: 1f else m.remove(meno)?.let { sily["$k/$meno"] = it }
        uloz()
    }

    fun nastavSilu(k: String, meno: String, s: Float) {
        sily["$k/$meno"] = s
        vyber[k]?.let { if (it.containsKey(meno)) it[meno] = s }
        uloz()
    }

    fun zmaz(k: String, f: File) { vyber[k]?.remove(f.name); f.delete(); uloz() }

    fun pocetZapnutych(k: String) = aktivne(k).size

    /** zapnuté LoRA, ktoré naozaj existujú: (cesta, sila) */
    fun aktivne(k: String): List<Pair<String, Float>> {
        val d = priecinok(k)
        return vyber[k].orEmpty().mapNotNull { (n, s) -> File(d, n).takeIf { it.isFile }?.let { it.path to s } }
    }

    fun pole(k: String): Pair<Array<String>, FloatArray> = aktivne(k).let { a -> a.map { it.first }.toTypedArray() to a.map { it.second }.toFloatArray() }

    fun pridany() { verzia++ }

    /** Alexia adaptéry – vlastné LoRA (slovenčina + osobnosť Alexie), vydanie „alexia-adapter“ na GitHube alexia-ai-releas.
     *  kluc = časť mena GGUF súboru modelu, ku ktorému adaptér patrí. Zapne sa len pri tom modeli. */
    data class AlexiaAdapter(val model: String, val kluc: String, val url: String) { val subor get() = url.substringAfterLast('/') }
    val ALEXIA = listOf(
        AlexiaAdapter("Qwen2.5 1.5B", "qwen2.5-1.5b-instruct", "https://github.com/havetkin-cyber/alexia-ai-releas/releases/download/alexia-adapter/alexia-qwen2.5-1.5b-instruct-lora.gguf"),
        AlexiaAdapter("Llama 3.2 3B", "llama-3.2-3b-instruct", "https://github.com/havetkin-cyber/alexia-ai-releas/releases/download/alexia-adapter/alexia-llama-3.2-3b-instruct-lora.gguf"),
        AlexiaAdapter("Qwen2.5 3B", "qwen2.5-3b-instruct", "https://github.com/havetkin-cyber/alexia-ai-releas/releases/download/alexia-adapter/alexia-qwen2.5-3b-instruct-lora.gguf"),
        AlexiaAdapter("Qwen3 4B Instruct 2507", "qwen3-4b-instruct-2507", "https://github.com/havetkin-cyber/alexia-ai-releas/releases/download/alexia-adapter/alexia-qwen3-4b-instruct-2507-lora.gguf"),
        AlexiaAdapter("Gemma 3 4B", "gemma-3-4b-it", "https://github.com/havetkin-cyber/alexia-ai-releas/releases/download/alexia-adapter/alexia-gemma-3-4b-it-lora.gguf"),
        AlexiaAdapter("Phi-4 mini", "phi-4-mini-instruct", "https://github.com/havetkin-cyber/alexia-ai-releas/releases/download/alexia-adapter/alexia-phi-4-mini-instruct-lora.gguf"),
        AlexiaAdapter("Qwen2.5 7B", "qwen2.5-7b-instruct", "https://github.com/havetkin-cyber/alexia-ai-releas/releases/download/alexia-adapter/alexia-qwen2.5-7b-instruct-lora.gguf"),
        AlexiaAdapter("Mistral 7B v0.3", "mistral-7b-instruct-v0.3", "https://github.com/havetkin-cyber/alexia-ai-releas/releases/download/alexia-adapter/alexia-mistral-7b-instruct-v0.3-lora.gguf"),
        AlexiaAdapter("Llama 3.1 8B", "llama-3.1-8b-instruct", "https://github.com/havetkin-cyber/alexia-ai-releas/releases/download/alexia-adapter/alexia-llama-3.1-8b-instruct-lora.gguf"),
        AlexiaAdapter("Qwen3 8B", "qwen3-8b", "https://github.com/havetkin-cyber/alexia-ai-releas/releases/download/alexia-adapter/alexia-qwen3-8b-lora.gguf"),
        AlexiaAdapter("Gemma 3 12B", "gemma-3-12b-it", "https://github.com/havetkin-cyber/alexia-ai-releas/releases/download/alexia-adapter/alexia-gemma-3-12b-it-lora.gguf"),
        AlexiaAdapter("Qwen2.5 14B", "qwen2.5-14b-instruct", "https://github.com/havetkin-cyber/alexia-ai-releas/releases/download/alexia-adapter/alexia-qwen2.5-14b-instruct-lora.gguf"),
    )
    /** mená adaptérov, ktoré už sú vo vydaní alexia-adapter (null = nepodarilo sa zistiť) */
    @Volatile var alexiaVydane: Set<String>? = null
    fun nacitajVydane(): Set<String>? = runCatching {
        val c = java.net.URL("https://api.github.com/repos/havetkin-cyber/alexia-ai-releas/releases/tags/alexia-adapter").openConnection() as java.net.HttpURLConnection
        c.connectTimeout = 8000; c.readTimeout = 8000; c.setRequestProperty("Accept", "application/vnd.github+json")
        if (c.responseCode == 404) emptySet() else Regex("\"name\"\\s*:\\s*\"([^\"]+\\.gguf)\"").findAll(c.inputStream.bufferedReader().readText()).map { it.groupValues[1] }.toSet()
    }.getOrNull().also { if (it != null) alexiaVydane = it }

    private fun alexiaNesedi(meno: String, model: String?) = ALEXIA.any { it.subor == meno } && ALEXIA.none { it.subor == meno && model?.lowercase()?.contains(it.kluc) == true }

    /** LoRA pre chat bez Alexia adaptérov iného modelu */
    fun poleChatu(model: String?): Pair<Array<String>, FloatArray> =
        aktivne("chat").filterNot { alexiaNesedi(File(it.first).name, model?.let { m -> File(m).name }) }.let { a -> a.map { it.first }.toTypedArray() to a.map { it.second }.toFloatArray() }
}
