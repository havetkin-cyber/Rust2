package sk.alexia.ai

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Krátke info o LoRA z Hugging Face (po kliknutí v katalógu): na čo je, spúšťacie slová, licencia a úryvok popisu autora.
 * Popis autora sa preloží do jazyka appky (MyMemory, bez kľúča, jazyk autora sa rozpozná sám); keď preklad nejde, ostane anglicky.
 * Súbor je rovnaký v mobile (app) aj v PC (linux) – meniť oba.
 */
object LoraInfo {
    private val pamat = mutableMapOf<String, String>()

    /** blokuje – volať mimo hlavného vlákna */
    fun info(repo: String): String {
        val kluc = repo + "|" + (if (T.anglicky) "en" else "sk")
        synchronized(pamat) { pamat[kluc]?.let { return it } }
        val j = runCatching { JSONObject(stiahni("https://huggingface.co/api/models/$repo")) }.getOrNull()
        val karta = j?.optJSONObject("cardData")
        val readme = runCatching { stiahni("https://huggingface.co/$repo/raw/main/README.md") }.getOrDefault("")

        val riadky = mutableListOf<String>()
        // spúšťacie slová (instance_prompt / trigger)
        val spustac = karta?.optString("instance_prompt")?.takeIf { it.isNotBlank() && it != "null" }
            ?: Regex("(?im)^\\s*(?:[-*]\\s*)?\\**\\s*trigger(?:\\s*words?)?\\s*\\**\\s*[:：]\\s*\\**\\s*`?([^`\\n]{2,80})`?").find(readme)?.groupValues?.get(1)?.trim()
        if (!spustac.isNullOrBlank()) riadky += T("linfo_spustac", spustac.trim('*', ' ', '`'))
        val licencia = karta?.optString("license")?.takeIf { it.isNotBlank() && it != "null" }
            ?: j?.optJSONArray("tags")?.let { t -> (0 until t.length()).map { t.optString(it) }.firstOrNull { it.startsWith("license:") }?.removePrefix("license:") }
        if (!licencia.isNullOrBlank()) riadky += T("linfo_licencia", licencia)
        val typ = j?.optString("pipeline_tag")?.takeIf { it.isNotBlank() }
        if (typ != null) riadky += T("linfo_typ", typ)

        val popis = popisZReadme(readme)
        if (popis.isNotBlank()) {
            // do slovenčiny vždy; do angličtiny len keď autor nepísal latinkou (napr. rusky, čínsky)
            val nelatinka = popis.count { it.isLetter() && it.code > 0x24F } > popis.length / 5
            val prelozeny = if (!T.anglicky) preloz(popis, "sk") else if (nelatinka) preloz(popis, "en") else null
            riadky += prelozeny ?: popis
            if (!T.anglicky && prelozeny == null) riadky += T("linfo_bez_prekladu")
        } else riadky += T("linfo_bez_popisu")

        val vysledok = riadky.joinToString("\n")
        synchronized(pamat) { pamat[kluc] = vysledok }
        return vysledok
    }

    /** prvé zmysluplné odseky z README (bez hlavičky YAML, obrázkov, kódu, tabuliek, odkazov) */
    private fun popisZReadme(r: String): String {
        var t = r.replace("\r", "")
        if (t.startsWith("---")) t = t.substringAfter("\n---", t).substringAfter('\n', "")
        t = t.replace(Regex("```[\\s\\S]*?```"), " ")
            .replace(Regex("<[^>]+>"), " ")
            .replace(Regex("!\\[[^\\]]*]\\([^)]*\\)"), " ")
            .replace(Regex("\\[([^\\]]*)]\\([^)]*\\)"), "$1")
        val odseky = t.split(Regex("\\n\\s*\\n")).map { o ->
            o.lines().filter { l -> val s = l.trim(); s.isNotEmpty() && !s.startsWith("#") && !s.startsWith("|") && !s.startsWith(">") && !s.startsWith("-->") }
                .joinToString(" ") { it.trim().removePrefix("- ").removePrefix("* ") }
                .replace(Regex("[*_`]+"), "").replace(Regex("\\s+"), " ").trim()
        }.filter { it.length > 40 && it.count { c -> c.isLetter() } > it.length / 2 }
        val sb = StringBuilder()
        for (o in odseky) { if (sb.length + o.length > 450 && sb.isNotEmpty()) break; if (sb.isNotEmpty()) sb.append(' '); sb.append(o) }
        val s = sb.toString()
        return if (s.length > 500) s.take(500).substringBeforeLast(' ') + "…" else s
    }

    private fun preloz(text: String, ciel: String): String? = runCatching {
        val j = JSONObject(stiahni("https://api.mymemory.translated.net/get?langpair=Autodetect%7C$ciel&q=" + URLEncoder.encode(text.take(480), "UTF-8")))
        val p = j.optJSONObject("responseData")?.optString("translatedText").orEmpty()
        if (j.optInt("responseStatus") != 200 || p.isBlank() || p.contains("MYMEMORY WARNING", true)) null
        else p.replace("&#39;", "'").replace("&quot;", "\"").replace("&amp;", "&")
    }.getOrNull()

    private fun stiahni(adresa: String): String {
        val c = URL(adresa).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000; c.readTimeout = 15_000
        c.setRequestProperty("User-Agent", "AlexiaAI")
        try {
            if (c.responseCode != 200) throw IllegalStateException("HTTP ${c.responseCode}")
            return c.inputStream.bufferedReader().readText()
        } finally { c.disconnect() }
    }
}
