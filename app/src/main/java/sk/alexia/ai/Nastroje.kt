package sk.alexia.ai

import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/**
 * Nástroje v chate: čas a dátum, kalkulačka, počasie (Open-Meteo), hľadanie (Wikipédia)
 * a pripomienky. Výsledok sa pridá len k poslednej otázke – nie do systému, inak by sa uložená pamäť modelu
 * (spoločný začiatok rozhovoru) zakaždým prepočítala.
 * Súbor je rovnaký v mobile (app) aj v PC (linux) – meniť oba.
 */
object Nastroje {
    /** platforma: zobrazí upozornenie pripomienky v danom čase (ms od 1970) */
    var naplanuj: ((Long, String) -> Unit)? = null

    private val sk = Locale.forLanguageTag("sk")
    private const val UA = "AlexiaAI/1.0 (offline chat; tools)"

    // ---------------------------------------------------------------- priame odpovede (bez modelu)

    /** pripomienka – odpovie hneď, model netreba; null = nie je to pripomienka */
    fun priamaOdpoved(text: String): String? {
        val t = text.trim()
        val m = Regex("^(?:prosím\\s+)?(?:pripome[ňn](?:\\s+mi)?|remind me)\\s+(.+)$", RegexOption.IGNORE_CASE).find(t) ?: return null
        val (kedy, co) = casPripomienky(m.groupValues[1]) ?: return T("nastroj_pripomienka_cas")
        val cas = kedy.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        if (cas <= System.currentTimeMillis()) return T("nastroj_pripomienka_cas")
        val ulozit = co.ifBlank { T("nastroj_pripomienka_bez") }
        Pripomienky.pridaj(cas, ulozit)
        naplanuj?.invoke(cas, ulozit)
        val den = when (kedy.toLocalDate()) {
            LocalDate.now() -> T("nastroj_dnes"); LocalDate.now().plusDays(1) -> T("nastroj_zajtra")
            else -> kedy.format(DateTimeFormatter.ofPattern("d. M. yyyy"))
        }
        return "⏰ " + T("nastroj_pripomeniem", ulozit, den, kedy.format(DateTimeFormatter.ofPattern("H:mm")))
    }

    /** „o 10 minút zavolať mame“, „o 18:30 lieky“, „zajtra o 8 budík“ → (čas, čo) */
    private fun casPripomienky(s: String): Pair<LocalDateTime, String>? {
        var zvysok = s.trim()
        var datum = LocalDate.now()
        Regex("\\b(zajtra|tomorrow)\\b", RegexOption.IGNORE_CASE).find(zvysok)?.let { datum = datum.plusDays(1); zvysok = zvysok.removeRange(it.range) }
        Regex("\\b(pozajtra)\\b", RegexOption.IGNORE_CASE).find(zvysok)?.let { datum = LocalDate.now().plusDays(2); zvysok = zvysok.removeRange(it.range) }
        // relatívne: o 10 minút / za 2 hodiny / in 5 minutes
        Regex("\\b(?:o|za|in)\\s+(\\d+(?:[.,]\\d+)?)\\s*(sek\\w*|s\\b|min\\w*|m\\b|hod\\w*|h\\b|hour\\w*|second\\w*)", RegexOption.IGNORE_CASE).find(zvysok)?.let { r ->
            val n = r.groupValues[1].replace(',', '.').toDouble()
            val j = r.groupValues[2].lowercase()
            val sekund = when { j.startsWith("s") -> n; j.startsWith("h") -> n * 3600; else -> n * 60 }.toLong()
            return LocalDateTime.now().plusSeconds(sekund) to cisti(zvysok.removeRange(r.range))
        }
        // presný čas: o 18:30 / o 7.15 / o 8 / at 9
        Regex("\\b(?:o|at|na)\\s+(\\d{1,2})(?:[:.](\\d{2}))?\\s*(?:hod\\w*|h\\b)?", RegexOption.IGNORE_CASE).find(zvysok)?.let { r ->
            val hod = r.groupValues[1].toInt(); val min = r.groupValues[2].toIntOrNull() ?: 0
            if (hod > 23 || min > 59) return null
            var kedy = LocalDateTime.of(datum, LocalTime.of(hod, min))
            if (kedy.isBefore(LocalDateTime.now()) && datum == LocalDate.now()) kedy = kedy.plusDays(1)
            return kedy to cisti(zvysok.removeRange(r.range))
        }
        return null
    }

    private fun cisti(s: String) = s.replace(Regex("^\\s*(?:,|že|aby|to|na|nech|:)\\s+", RegexOption.IGNORE_CASE), "")
        .replace(Regex("\\s+"), " ").trim().trim(',', '.', ':').trim()

    // ---------------------------------------------------------------- kontext pre model

    class Vysledok(val kontext: String, val stav: String)

    /** ktorý nástroj otázka potrebuje (bez siete) – na zobrazenie stavu; null = žiadny */
    fun stav(text: String): String? = when {
        jePocasie(text) -> T("nastroj_stav_pocasie")
        webDotaz(text) != null -> T("nastroj_stav_web")
        else -> null
    }

    /** spustí nástroje pre otázku (môže ísť na internet – volať mimo hlavného vlákna); null = nič */
    fun kontext(text: String, web: Boolean = true): String? {
        val casti = mutableListOf<String>()
        if (jeCas(text)) casti += casTeraz()
        vypocet(text)?.let { casti += it }
        if (jePocasie(text)) casti += runCatching { pocasie(text) }.getOrElse { T("nastroj_pocasie_chyba") }
        else if (web) webDotaz(text)?.let { q -> casti += runCatching { hladaj(q) }.getOrElse { T("nastroj_web_chyba") } }
        if (casti.isEmpty()) return null
        return T("nastroj_uvod") + "\n" + casti.joinToString("\n\n")
    }

    // ---------------------------------------------------------------- čas

    private fun jeCas(t: String) = Regex("\\b(koľko je hod|kolko je hod|aký je dnes|aky je dnes|aký je deň|aky je den|aký je dátum|aky je datum|dátum|datum|čas|cas|dnes|zajtra|včera|vcera|týždeň|tyzden|what time|what day|today|date)\\b", RegexOption.IGNORE_CASE).containsMatchIn(t)

    private fun casTeraz(): String {
        val n = LocalDateTime.now()
        val den = n.dayOfWeek.getDisplayName(TextStyle.FULL, sk)
        return T("nastroj_cas", den, n.format(DateTimeFormatter.ofPattern("d. MMMM yyyy", sk)), n.format(DateTimeFormatter.ofPattern("H:mm")))
    }

    // ---------------------------------------------------------------- kalkulačka

    private fun vypocet(t: String): String? {
        var s = " " + t.lowercase() + " "
        // percentá: 20 % z 150
        Regex("(\\d+(?:[.,]\\d+)?)\\s*(?:%|percent\\w*)\\s*(?:z|zo|of)\\s*(\\d+(?:[.,]\\d+)?)").find(s)?.let {
            val a = it.groupValues[1].replace(',', '.').toDouble(); val b = it.groupValues[2].replace(',', '.').toDouble()
            return T("nastroj_vypocet", "${it.groupValues[1]} % z ${it.groupValues[2]}", cislo(a * b / 100))
        }
        for ((k, v) in listOf("krát" to "*", "krat" to "*", "times" to "*", "deleno" to "/", "delené" to "/", "lomeno" to "/", "divided by" to "/",
            "plus" to "+", "mínus" to "-", "minus" to "-", "na druhú" to "^2", "na tretiu" to "^3", "×" to "*", "÷" to "/", "·" to "*"))
            s = s.replace(k, v)
        s = s.replace(Regex("(?<=\\d)\\s*x\\s*(?=\\d)"), "*")
        s = Regex("(?:odmocnina|sqrt)\\s*(?:z|zo|of)?\\s*\\(?\\s*(\\d+(?:[.,]\\d+)?)\\s*\\)?").replace(s) { "sqrt(" + it.groupValues[1] + ")" }
        val vyraz = Regex("(?:sqrt\\()?[\\d(][\\d\\s.,()+\\-*/^]*[\\d)]").findAll(s).map { it.value.trim() }
            .filter { Regex("\\d\\s*[-+*/^]\\s*[\\d(s]|sqrt").containsMatchIn(it) }.maxByOrNull { it.length } ?: return null
        val v = runCatching { Pocty(vyraz.replace(Regex("(?<=\\d),(?=\\d)"), ".")).hodnota() }.getOrNull() ?: return null
        if (v.isNaN() || v.isInfinite()) return null
        return T("nastroj_vypocet", vyraz, cislo(v))
    }

    private fun cislo(v: Double): String =
        if (v == Math.floor(v) && Math.abs(v) < 1e15) v.toLong().toString()
        else java.math.BigDecimal(v).round(java.math.MathContext(10)).stripTrailingZeros().toPlainString()

    /** malý parser: + - * / ^ zátvorky, sqrt() */
    private class Pocty(val s: String) {
        var i = 0
        fun hodnota(): Double { val v = sucet(); medzery(); require(i == s.length); return v }
        private fun medzery() { while (i < s.length && s[i] == ' ') i++ }
        private fun sucet(): Double { var v = sucin(); while (true) { medzery(); when { jeZnak('+') -> v += sucin(); jeZnak('-') -> v -= sucin(); else -> return v } } }
        private fun sucin(): Double { var v = mocnina(); while (true) { medzery(); when { jeZnak('*') -> v *= mocnina(); jeZnak('/') -> v /= mocnina(); else -> return v } } }
        private fun mocnina(): Double { val z = unarny(); medzery(); return if (jeZnak('^')) Math.pow(z, mocnina()) else z }
        private fun unarny(): Double { medzery(); return if (jeZnak('-')) -unarny() else if (jeZnak('+')) unarny() else cast() }
        private fun cast(): Double {
            medzery()
            if (s.startsWith("sqrt(", i)) { i += 5; val v = sucet(); medzery(); require(jeZnak(')')); return Math.sqrt(v) }
            if (jeZnak('(')) { val v = sucet(); medzery(); require(jeZnak(')')); return v }
            val z = i; while (i < s.length && (s[i].isDigit() || s[i] == '.')) i++
            require(i > z); return s.substring(z, i).toDouble()
        }
        private fun jeZnak(c: Char): Boolean { if (i < s.length && s[i] == c) { i++; return true }; return false }
    }

    // ---------------------------------------------------------------- počasie (Open-Meteo, bez kľúča)

    private fun jePocasie(t: String) = Regex("(počasi|pocasi|predpoveď|predpoved|bude pršať|bude prsat|prší|prsi|sneží|snezi|teplota vonku|aká je teplota|aka je teplota|koľko je stupňov|kolko je stupnov|weather|forecast)", RegexOption.IGNORE_CASE).containsMatchIn(t)

    private fun pocasie(t: String): String {
        val mesto = Regex("\\b(?:v|vo|na|pre|in|for)\\s+(\\p{Lu}[\\p{L}-]+(?:[ -]\\p{Lu}[\\p{L}-]+)?)").find(t)?.groupValues?.get(1)
            ?: Pamat.mesto() ?: return T("nastroj_pocasie_mesto")
        val miesto = kandidati(mesto).firstNotNullOfOrNull { geokod(it) } ?: return T("nastroj_pocasie_nenajdene", mesto)
        val (lat, lon, nazov) = miesto
        val j = JSONObject(stiahni("https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
            "&current=temperature_2m,apparent_temperature,weather_code,wind_speed_10m,relative_humidity_2m,precipitation" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max&timezone=auto&forecast_days=4"))
        val c = j.getJSONObject("current")
        val sb = StringBuilder(T("nastroj_pocasie_teraz", nazov, c.getDouble("temperature_2m"), c.getDouble("apparent_temperature"),
            popisPocasia(c.getInt("weather_code")), c.getDouble("wind_speed_10m"), c.getInt("relative_humidity_2m")))
        val d = j.getJSONObject("daily")
        val dni = d.getJSONArray("time")
        for (k in 0 until dni.length()) {
            val den = LocalDate.parse(dni.getString(k))
            val meno = when (k) { 0 -> T("nastroj_dnes"); 1 -> T("nastroj_zajtra"); else -> den.dayOfWeek.getDisplayName(TextStyle.FULL, sk) }
            sb.append("\n").append(T("nastroj_pocasie_den", meno, popisPocasia(d.getJSONArray("weather_code").getInt(k)),
                d.getJSONArray("temperature_2m_min").getDouble(k), d.getJSONArray("temperature_2m_max").getDouble(k),
                d.getJSONArray("precipitation_probability_max").optInt(k, 0)))
        }
        return sb.toString()
    }

    /** „v Bratislave“ → Bratislava, „v Košiciach“ → Košice, „v Trenčíne“ → Trenčín… */
    private fun kandidati(m: String): List<String> {
        val z = linkedSetOf(m)
        val p = listOf("iciach" to "ice", "ach" to "y", "ach" to "a", "ách" to "y", "ove" to "ov", "ine" to "ina", "íne" to "ín", "ne" to "na",
            "ve" to "va", "le" to "la", "ke" to "ka", "ici" to "ica", "i" to "a", "e" to "a", "e" to "", "u" to "", "ku" to "k", "ťi" to "ť")
        for ((a, b) in p) if (m.endsWith(a)) z += m.dropLast(a.length) + b
        return z.toList()
    }

    private fun geokod(meno: String): Triple<Double, Double, String>? = runCatching {
        val j = JSONObject(stiahni("https://geocoding-api.open-meteo.com/v1/search?count=1&language=sk&name=" + URLEncoder.encode(meno, "UTF-8")))
        val r = j.optJSONArray("results")?.optJSONObject(0) ?: return null
        Triple(r.getDouble("latitude"), r.getDouble("longitude"), r.getString("name") + (r.optString("country").let { if (it.isNotBlank()) ", $it" else "" }))
    }.getOrNull()

    private fun popisPocasia(k: Int) = T(when (k) {
        0 -> "poc_jasno"; 1, 2 -> "poc_polojasno"; 3 -> "poc_zamracene"; 45, 48 -> "poc_hmla"
        51, 53, 55, 56, 57 -> "poc_mrholenie"; 61, 63, 80, 81 -> "poc_dazd"; 65, 82 -> "poc_silny_dazd"; 66, 67 -> "poc_mrznuci_dazd"
        71, 73, 77, 85 -> "poc_sneh"; 75, 86 -> "poc_silny_sneh"; 95, 96, 99 -> "poc_burka"; else -> "poc_nezname"
    })

    // ---------------------------------------------------------------- web

    /** hľadá sa len na výslovný pokyn („vyhľadaj…“, „na internete…“) – inak nič neodchádza von */
    private val webSlova = Regex("(?:vyhľadaj|vyhladaj|googli|pogoogli|na\\s+(?:webe|internete|nete|googli)|online|search(?:\\s+the\\s+web)?|look\\s+up|on\\s+the\\s+(?:web|internet)|aktuálne\\s+správy|aktualne\\s+spravy|najnovšie\\s+správy|najnovsie\\s+spravy)", RegexOption.IGNORE_CASE)

    fun webDotaz(t: String): String? {
        if (!webSlova.containsMatchIn(t)) return null
        val q = webSlova.replace(t, " ").replace(Regex("^\\s*(?:mi|prosím|prosim|a|,|:)\\s+", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s+"), " ").trim().trim('?', '.', '!', ',', ':').trim()
        return q.ifBlank { if (Regex("správy|spravy", RegexOption.IGNORE_CASE).containsMatchIn(t)) "správy dnes" else null }
    }

    private fun hladaj(q: String): String {
        // Wikipédia (bez kľúča, bez sledovania); keď v jazyku appky nič nie je, skúsi anglickú
        val jazyk = if (T.anglicky) "en" else "sk"
        val vysledky = runCatching { wikipedia(q, jazyk) }.getOrDefault(emptyList())
            .ifEmpty { if (jazyk != "en") runCatching { wikipedia(q, "en") }.getOrDefault(emptyList()) else emptyList() }
        if (vysledky.isEmpty()) return T("nastroj_web_nic", q)
        return T("nastroj_web", q) + "\n" + vysledky.mapIndexed { i, (nadpis, uryvok, adr) -> "${i + 1}. $nadpis – $uryvok ($adr)" }.joinToString("\n")
    }

    private fun wikipedia(q: String, jazyk: String): List<Triple<String, String, String>> {
        val j = JSONObject(stiahni("https://$jazyk.wikipedia.org/w/api.php?action=query&list=search&format=json&srlimit=4&srsearch=" + URLEncoder.encode(q, "UTF-8")))
        val a = j.getJSONObject("query").getJSONArray("search")
        val vysledky = (0 until a.length()).map { a.getJSONObject(it) }.map { it.getString("title") to bezHtml(it.optString("snippet")) }
        // úvod prvého článku (presnejší ako úryvok)
        val uvod = vysledky.firstOrNull()?.let { (t, _) -> runCatching {
            JSONObject(stiahni("https://$jazyk.wikipedia.org/api/rest_v1/page/summary/" + URLEncoder.encode(t.replace(' ', '_'), "UTF-8").replace("+", "%20"))).optString("extract")
        }.getOrNull() }
        return vysledky.mapIndexed { i, (t, s) ->
            Triple(t, if (i == 0 && !uvod.isNullOrBlank()) uvod.take(700) else s, "https://$jazyk.wikipedia.org/wiki/" + URLEncoder.encode(t.replace(' ', '_'), "UTF-8"))
        }
    }

    private fun bezHtml(s: String) = s.replace(Regex("<[^>]+>"), "").replace("&amp;", "&").replace("&quot;", "\"").replace("&#x27;", "'")
        .replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">").replace("&nbsp;", " ").replace(Regex("\\s+"), " ").trim()

    private fun stiahni(adresa: String): String {
        val c = URL(adresa).openConnection() as HttpURLConnection
        c.connectTimeout = 8000; c.readTimeout = 10000
        c.setRequestProperty("User-Agent", UA); c.setRequestProperty("Accept-Language", "sk,en;q=0.8")
        try { return c.inputStream.bufferedReader().readText() } finally { c.disconnect() }
    }
}

/** uložené pripomienky (aby sa po reštarte appky / PC znova naplánovali) */
object Pripomienky {
    private val subor get() = File(Platforma.priecinok, "pripomienky.json")

    @Synchronized fun pridaj(cas: Long, text: String) {
        val a = zoznam().toMutableList().apply { add(cas to text) }.filter { it.first > System.currentTimeMillis() - 60_000 }
        val j = org.json.JSONArray(); a.forEach { j.put(JSONObject().put("cas", it.first).put("text", it.second)) }
        runCatching { subor.writeText(j.toString()) }
    }

    @Synchronized fun zoznam(): List<Pair<Long, String>> = runCatching {
        val j = org.json.JSONArray(subor.readText())
        (0 until j.length()).map { j.getJSONObject(it) }.map { it.getLong("cas") to it.getString("text") }
    }.getOrDefault(emptyList())

    @Synchronized fun odstran(cas: Long) {
        val a = zoznam().filter { it.first != cas }
        val j = org.json.JSONArray(); a.forEach { j.put(JSONObject().put("cas", it.first).put("text", it.second)) }
        runCatching { subor.writeText(j.toString()) }
    }

    /** po štarte: znova naplánuje budúce pripomienky */
    fun obnov() { zoznam().filter { it.first > System.currentTimeMillis() }.forEach { (c, t) -> Nastroje.naplanuj?.invoke(c, t) } }
}
