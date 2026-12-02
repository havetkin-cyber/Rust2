package sk.alexia.ai

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec

/**
 * Pamäť Alexie: čo vie o používateľovi naprieč chatmi („zapamätaj si…“, „volám sa…“, „bývam v…“).
 * Uložené šifrovane (AES-256 ako história), pridáva sa do systémovej správy modelu.
 * Súbor je rovnaký v mobile (app) aj v PC (linux) – meniť oba.
 */
object Pamat {
    val fakty = mutableStateListOf<String>()
    var zapnuta by mutableStateOf(true)
        private set
    private var nacitana = false
    private val subor get() = File(Platforma.priecinok, "pamat.enc")

    @Synchronized fun nacitaj() {
        if (nacitana) return; nacitana = true
        runCatching {
            val b = subor.readBytes()
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, Sifra.kluc(), GCMParameterSpec(128, b, 0, 12))
            val j = JSONObject(String(c.doFinal(b, 12, b.size - 12), Charsets.UTF_8))
            zapnuta = j.optBoolean("zapnuta", true)
            val a = j.optJSONArray("fakty") ?: JSONArray()
            fakty.clear(); for (i in 0 until a.length()) fakty += a.getString(i)
        }
    }

    @Synchronized private fun uloz() {
        val j = JSONObject().put("zapnuta", zapnuta).put("fakty", JSONArray(fakty.toList()))
        runCatching {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.ENCRYPT_MODE, Sifra.kluc())
            val tmp = File(subor.path + ".tmp"); tmp.writeBytes(c.iv + c.doFinal(j.toString().toByteArray(Charsets.UTF_8)))
            if (!tmp.renameTo(subor)) { subor.delete(); tmp.renameTo(subor) }
        }
    }

    fun nastavZapnuta(z: Boolean) { nacitaj(); zapnuta = z; uloz() }
    fun zmaz(f: String) { nacitaj(); fakty.remove(f); uloz() }
    fun zmazVsetko() { nacitaj(); fakty.clear(); uloz() }

    fun pridaj(f: String) {
        nacitaj()
        val t = f.trim().trimEnd('.', '!').replaceFirstChar { it.uppercase() }
        if (t.length < 3) return
        // rovnaká téma (napr. nové meno / bydlisko) nahradí starý údaj
        tema(t)?.let { k -> fakty.removeAll { tema(it) == k } }
        if (fakty.none { it.equals(t, true) }) fakty += t
        while (fakty.size > 60) fakty.removeAt(0)
        uloz()
    }

    /** text do systémovej správy (prázdny, keď nie je čo) */
    fun prompt(): String {
        nacitaj()
        if (!zapnuta || fakty.isEmpty()) return ""
        return T("pamat_prompt") + "\n" + fakty.joinToString("\n") { "- $it" }
    }

    /** bydlisko používateľa (pre počasie bez mesta) */
    fun mesto(): String? {
        nacitaj()
        return fakty.firstNotNullOfOrNull { Regex("^(?:Býva|Lives)\\s+(?:v|vo|in)\\s+(.+)$", RegexOption.IGNORE_CASE).find(it)?.groupValues?.get(1) }
    }

    private fun tema(f: String): String? = when {
        f.startsWith("Volá sa", true) || f.startsWith("Name:", true) -> "meno"
        f.startsWith("Býva", true) -> "byva"
        f.startsWith("Má ", true) && f.contains("rokov", true) -> "vek"
        f.startsWith("Pracuje", true) -> "praca"
        else -> null
    }

    /** príkazy pamäte – odpovie hneď bez modelu; null = nie je to príkaz */
    fun prikaz(text: String): String? {
        val t = text.trim()
        Regex("^(?:prosím\\s+)?(?:zapamätaj|zapamataj|pamätaj|pamataj)\\s+si(?:\\s*,)?\\s+(?:že\\s+|ze\\s+)?(.+)$", RegexOption.IGNORE_CASE).find(t)?.let {
            val f = naTretiuOsobu(it.groupValues[1])
            pridaj(f); return "🧠 " + T("pamat_ulozene", f.trimEnd('.'))
        }
        Regex("^remember(?:\\s+that)?\\s+(.+)$", RegexOption.IGNORE_CASE).find(t)?.let {
            pridaj(it.groupValues[1]); return "🧠 " + T("pamat_ulozene", it.groupValues[1].trimEnd('.'))
        }
        if (Regex("^(?:zabudni|forget)\\s+(?:všetko|vsetko|everything)", RegexOption.IGNORE_CASE).containsMatchIn(t)) {
            zmazVsetko(); return "🧠 " + T("pamat_zmazane_vsetko")
        }
        Regex("^(?:zabudni|forget)(?:\\s+(?:na|že|ze|that))?\\s+(.+)$", RegexOption.IGNORE_CASE).find(t)?.let { m ->
            nacitaj()
            val slova = m.groupValues[1].lowercase().split(Regex("[^\\p{L}\\d]+")).filter { it.length > 2 }
            val zmaz = fakty.filter { f -> slova.any { f.lowercase().contains(it) } }
            if (zmaz.isEmpty()) return "🧠 " + T("pamat_nenajdene")
            fakty.removeAll(zmaz); uloz()
            return "🧠 " + T("pamat_zabudnute", zmaz.joinToString("; "))
        }
        if (Regex("(čo|co)\\s+(si\\s+)?(o\\s+mne\\s+)?(vieš|vies|pamätáš|pamatas)(\\s+o\\s+mne)?\\s*\\??$|what do you (know|remember) about me", RegexOption.IGNORE_CASE).containsMatchIn(t)) {
            nacitaj()
            return "🧠 " + if (fakty.isEmpty()) T("pamat_prazdna") else T("pamat_zoznam") + "\n" + fakty.joinToString("\n") { "• $it" }
        }
        return null
    }

    /** sám si všimne základné údaje („volám sa Peter“, „bývam v Žiline“, „mám 30 rokov“) */
    fun vsimniSi(text: String) {
        nacitaj()
        if (!zapnuta) return
        val t = text.trim()
        Regex("\\b(?:volám sa|volam sa|moje meno je|my name is|i am called)\\s+(\\p{Lu}[\\p{L}-]+)").find(t)?.let { pridaj("Volá sa " + it.groupValues[1]) }
        Regex("\\b(?:bývam|byvam|žijem|zijem|i live)\\s+(v|vo|in)\\s+(\\p{Lu}[\\p{L}-]+(?:[ -]\\p{Lu}[\\p{L}-]+)?)").find(t)?.let { pridaj("Býva " + it.groupValues[1] + " " + it.groupValues[2]) }
        Regex("\\b(?:mám|mam|i am|i'm)\\s+(\\d{1,2})\\s*(?:rokov|roky|rok|years? old)").find(t)?.let { pridaj("Má " + it.groupValues[1] + " rokov") }
        Regex("\\b(?:pracujem ako|robím ako|robim ako|som povolaním|i work as an?)\\s+([\\p{L} -]{3,40})", RegexOption.IGNORE_CASE).find(t)?.let { pridaj("Pracuje ako " + it.groupValues[1].trim()) }
    }

    /** „mám rád kávu“ → „Má rád kávu“ (aby model vedel, že ide o používateľa) */
    private fun naTretiuOsobu(s: String): String {
        var t = s.trim()
        val z = listOf("mám" to "má", "mam" to "má", "som" to "je", "bývam" to "býva", "volám sa" to "volá sa", "pracujem" to "pracuje",
            "chodím" to "chodí", "mám rád" to "má rád", "mám rada" to "má rada", "nemám" to "nemá", "rád" to "rád", "moja" to "jeho/jej", "môj" to "jeho/jej", "moje" to "jeho/jej", "moji" to "jeho/jej")
        for ((a, b) in z) t = t.replace(Regex("(?i)^$a\\b"), b).replace(Regex("(?i)(?<=\\s)$a\\b"), b)
        return t.replaceFirstChar { it.uppercase() }
    }
}
