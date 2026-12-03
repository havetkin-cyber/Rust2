package sk.alexia.ai

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

data class OdporucanyModel(val nazov: String, val popis: String, val url: String, val mb: Int)

/** Modely GGUF v priečinku appky (filesDir/modely). Appka nesiaha na iné súbory v mobile. */
object Modely {
    val odporucane = listOf(
        OdporucanyModel("Qwen2.5 0.5B", "najrýchlejší, pre slabšie mobily",
            "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/qwen2.5-0.5b-instruct-q4_0.gguf", 430),
        OdporucanyModel("Qwen2.5 1.5B", "dobrý pomer rýchlosti a kvality",
            "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/qwen2.5-1.5b-instruct-q4_0.gguf", 1070),
        OdporucanyModel("Qwen2.5 3B", "najmúdrejší, potrebuje 6+ GB RAM",
            "https://huggingface.co/Qwen/Qwen2.5-3B-Instruct-GGUF/resolve/main/qwen2.5-3b-instruct-q4_0.gguf", 2000),
    )

    fun priecinok(c: Context) = File(c.filesDir, "modely").apply { mkdirs() }

    fun zoznam(c: Context): List<File> =
        priecinok(c).listFiles { f -> f.isFile && f.name.endsWith(".gguf", ignoreCase = true) }
            ?.sortedBy { it.name.lowercase() } ?: emptyList()

    private fun bezpecneMeno(n: String) = n.replace(Regex("[^A-Za-z0-9._-]"), "_").let {
        if (it.endsWith(".gguf", ignoreCase = true) || it.endsWith(".safetensors", ignoreCase = true)) it else "$it.gguf"
    }

    /** GGUF má hlavičku "GGUF"; safetensors (len pre obrázkové modely) začína dĺžkou hlavičky a '{' */
    private fun platny(f: File, ajSafetensors: Boolean): Boolean {
        if (f.length() < 1024) return false
        val b = f.inputStream().use { i -> ByteArray(9).also { i.read(it) } }
        if (b.copyOfRange(0, 4).contentEquals("GGUF".toByteArray())) return true
        return ajSafetensors && f.name.removeSuffix(".part").endsWith(".safetensors", true) && b[8] == '{'.code.toByte()
    }

    /** skopíruje model, ktorý si používateľ vybral v systémovom výbere súborov */
    fun importuj(c: Context, uri: Uri, priebeh: (Float) -> Unit, kam: File = priecinok(c), ajSafetensors: Boolean = false): File {
        var meno = "model.gguf"; var velkost = -1L
        c.contentResolver.query(uri, null, null, null, null)?.use { k ->
            if (k.moveToFirst()) {
                k.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let { meno = k.getString(it) }
                k.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 }?.let { velkost = k.getLong(it) }
            }
        }
        val ciel = File(kam, bezpecneMeno(meno)); val tmp = File(ciel.path + ".part")
        c.contentResolver.openInputStream(uri)!!.use { i ->
            tmp.outputStream().use { o -> kopiruj(i, o, velkost, priebeh) }
        }
        if (!platny(tmp, ajSafetensors)) { tmp.delete(); throw IllegalStateException("Súbor nie je podporovaný model") }
        ciel.delete(); tmp.renameTo(ciel)
        return ciel
    }

    /** stiahne model z odkazu (Hugging Face presmeruje na iný server – presmerovania riešime sami) */
    fun stiahni(c: Context, odkazPouzivatela: String, priebeh: (Float) -> Unit, zrusene: () -> Boolean, kam: File = priecinok(c), ajSafetensors: Boolean = false): File {
        val odkaz = upravOdkaz(odkazPouzivatela)
        var url = URL(odkaz.trim()); var k: HttpURLConnection; var skoky = 0
        while (true) {
            k = url.openConnection() as HttpURLConnection
            k.instanceFollowRedirects = false; k.connectTimeout = 20_000; k.readTimeout = 60_000
            k.setRequestProperty("User-Agent", "AlexiaAI (Android)")
            val kod = k.responseCode
            if (kod in 300..399 && skoky++ < 8) { url = URL(url, k.getHeaderField("Location")); k.disconnect(); continue }
            if (kod != 200) throw IllegalStateException("Server vrátil $kod")
            break
        }
        val meno = Uri.parse(url.toString()).lastPathSegment?.takeIf { it.isNotBlank() }
            ?: Uri.parse(odkaz).lastPathSegment ?: "model.gguf"
        val povodne = Uri.parse(odkaz).lastPathSegment
        val ok = { n: String? -> n != null && (n.endsWith(".gguf", true) || n.endsWith(".safetensors", true)) }
        val ciel = File(kam, bezpecneMeno(if (ok(povodne)) povodne!! else meno))
        val tmp = File(ciel.path + ".part")
        val spolu = k.contentLengthLong
        k.inputStream.use { i -> tmp.outputStream().use { o -> kopiruj(i, o, spolu, priebeh, zrusene) } }
        if (zrusene()) { tmp.delete(); throw InterruptedException("Zrušené") }
        if ((spolu > 0 && tmp.length() != spolu) || !platny(tmp, ajSafetensors)) { tmp.delete(); throw IllegalStateException("Stiahnutý súbor nie je celý podporovaný model") }
        ciel.delete(); tmp.renameTo(ciel)
        return ciel
    }

    /**
     * Odkaz z Hugging Face prerobí na priamy súbor: …/blob/… → …/resolve/…, bez ?download=true;
     * odkaz na celý repozitár → vyberie GGUF (najradšej Q4_0, potom Q4_K_M, inak najmenší).
     */
    fun upravOdkaz(o: String): String {
        var u = o.trim().substringBefore('?').substringBefore('#')
        if (!u.startsWith("http")) u = "https://$u"
        u = u.replace("://hf.co/", "://huggingface.co/")
        if (!u.contains("huggingface.co")) return if (o.trim().startsWith("http")) o.trim() else u
        u = u.replace("/blob/", "/resolve/")
        if (u.contains("/resolve/")) return u
        val m = Regex("huggingface\\.co/([^/]+)/([^/]+)").find(u) ?: return u
        val repo = "${m.groupValues[1]}/${m.groupValues[2]}"
        val k = URL("https://huggingface.co/api/models/$repo/tree/main?recursive=true").openConnection() as HttpURLConnection
        k.setRequestProperty("User-Agent", "AlexiaAI (Android)"); k.connectTimeout = 20_000; k.readTimeout = 30_000
        val a = org.json.JSONArray(k.inputStream.bufferedReader().readText())
        val ggufy = (0 until a.length()).map { a.getJSONObject(it) }
            .filter { it.optString("type") == "file" && it.optString("path").endsWith(".gguf", true) && !it.optString("path").contains("mmproj", true) }
            .map { it.optString("path") to it.optLong("size") }
            .filter { !Regex("-\\d{5}-of-\\d{5}").containsMatchIn(it.first) }
        if (ggufy.isEmpty()) throw IllegalStateException("V repozitári $repo nie je žiadny GGUF model")
        // mobil: Q4_0 je na ARM najrýchlejší (llama.cpp ho preskladá pre rýchle jadrá KleidiAI / i8mm)
        val vyber = ggufy.firstOrNull { it.first.contains("Q4_0", true) } ?: ggufy.firstOrNull { it.first.contains("Q4_K_M", true) } ?: ggufy.minBy { it.second }
        return "https://huggingface.co/$repo/resolve/main/${vyber.first}"
    }

    private fun kopiruj(i: java.io.InputStream, o: java.io.OutputStream, spolu: Long, priebeh: (Float) -> Unit, zrusene: () -> Boolean = { false }) {
        val b = ByteArray(1 shl 16); var n: Int; var h = 0L; var posledne = 0L
        while (i.read(b).also { n = it } > 0) {
            if (zrusene()) return
            o.write(b, 0, n); h += n
            if (spolu > 0 && h - posledne > (1 shl 20)) { posledne = h; priebeh(h.toFloat() / spolu) }
        }
        priebeh(1f)
    }

    fun velkost(f: File): String = f.length().let { if (it > 1_000_000_000) "%.2f GB".format(it / 1e9) else "%d MB".format(it / 1_000_000) }
}

/** Alexia adaptéry – vlastné LoRA (slovenčina + osobnosť Alexie), vydanie „alexia-adapter“ na GitHube alexia-ai-releas.
 *  kluc = časť mena GGUF súboru modelu, ku ktorému adaptér patrí; použije sa len pri tom modeli. */
object AlexiaAdapter {
    data class Adapter(val model: String, val kluc: String, val url: String) { val subor get() = url.substringAfterLast('/') }
    val zoznam = listOf(
        Adapter("Qwen2.5 1.5B", "qwen2.5-1.5b-instruct", "https://github.com/havetkin-cyber/alexia-ai-releas/releases/download/alexia-adapter/alexia-qwen2.5-1.5b-instruct-lora.gguf"),
        Adapter("Qwen2.5 3B", "qwen2.5-3b-instruct", "https://github.com/havetkin-cyber/alexia-ai-releas/releases/download/alexia-adapter/alexia-qwen2.5-3b-instruct-lora.gguf"),
        Adapter("Llama 3.2 3B", "llama-3.2-3b-instruct", "https://github.com/havetkin-cyber/alexia-ai-releas/releases/download/alexia-adapter/alexia-llama-3.2-3b-instruct-lora.gguf"),
        Adapter("Qwen3 4B Instruct 2507", "qwen3-4b-instruct-2507", "https://github.com/havetkin-cyber/alexia-ai-releas/releases/download/alexia-adapter/alexia-qwen3-4b-instruct-2507-lora.gguf"),
        Adapter("Gemma 3 4B", "gemma-3-4b-it", "https://github.com/havetkin-cyber/alexia-ai-releas/releases/download/alexia-adapter/alexia-gemma-3-4b-it-lora.gguf"),
        Adapter("Phi-4 mini", "phi-4-mini-instruct", "https://github.com/havetkin-cyber/alexia-ai-releas/releases/download/alexia-adapter/alexia-phi-4-mini-instruct-lora.gguf"),
    )
    /** mená adaptérov už vydaných na GitHube (null = zatiaľ nezistené) */
    @Volatile var vydane: Set<String>? = null
    fun nacitajVydane(): Set<String>? = runCatching {
        val c = java.net.URL("https://api.github.com/repos/havetkin-cyber/alexia-ai-releas/releases/tags/alexia-adapter").openConnection() as java.net.HttpURLConnection
        c.connectTimeout = 8000; c.readTimeout = 8000; c.setRequestProperty("Accept", "application/vnd.github+json")
        if (c.responseCode == 404) emptySet() else Regex("\"name\"\\s*:\\s*\"([^\"]+\\.gguf)\"").findAll(c.inputStream.bufferedReader().readText()).map { it.groupValues[1] }.toSet()
    }.getOrNull().also { if (it != null) vydane = it }
    fun priecinok(c: Context) = File(c.filesDir, "lora_chat").apply { mkdirs() }
    fun ma(c: Context, a: Adapter) = File(priecinok(c), a.subor).isFile
    /** stiahnutý adaptér pre tento model, alebo null */
    fun pre(c: Context, model: String): File? = pre(model)
    fun pre(model: String): File? {
        val m = File(model).name.lowercase()
        return zoznam.firstOrNull { m.contains(it.kluc) }?.let { File(File(Platforma.priecinok, "lora_chat"), it.subor) }?.takeIf { it.isFile }
    }
}
