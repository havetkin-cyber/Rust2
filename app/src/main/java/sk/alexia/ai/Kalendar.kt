package sk.alexia.ai

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/**
 * Kalendár z chatu: „/zapis 18.12.2026 doktor o 8:00“, „/zmena doktor na 19.12. o 9:00“, „/zrus doktor“, „/kalendar“.
 * Android zapisuje do systémového kalendára (Google…), PC robí súbor .ics a otvorí ho v kalendári počítača.
 * Pripomienka v appke sa pridá tam, kde nepripomenie kalendár sám.
 * Súbor je rovnaký v mobile (app) aj v PC (linux) – meniť oba.
 */
object Kalendar {
    /** zápis pre platformu */
    class Zapis(val uid: String, val cas: Long, val nazov: String, val celyDen: Boolean, val pripomienka: Long = 0L, val kalId: Long = -1L, val verzia: Int = 0) {
        fun json() = JSONObject().put("uid", uid).put("cas", cas).put("nazov", nazov).put("celyDen", celyDen).put("prip", pripomienka).put("kalId", kalId).put("verzia", verzia)
        fun kopia(cas: Long = this.cas, nazov: String = this.nazov, celyDen: Boolean = this.celyDen, pripomienka: Long = this.pripomienka, kalId: Long = this.kalId) =
            Zapis(uid, cas, nazov, celyDen, pripomienka, kalId, verzia + 1)
    }

    /** výsledok platformy: text pre používateľa, či pripomenie kalendár sám, id udalosti v systémovom kalendári */
    class Vysl(val text: String, val pripomina: Boolean, val kalId: Long = -1L)

    interface Platforma {
        fun zapis(z: Zapis): Vysl?
        fun zmen(z: Zapis): Vysl?
        fun zrus(z: Zapis): Boolean
        /** budúce udalosti zo systémového kalendára (čas, názov, celý deň) alebo null */
        fun udalosti(dni: Int): List<Triple<Long, String, Boolean>>?
    }

    var platforma: Platforma? = null

    // ---------------------------------------------------------------- uložené zápisy (kalendar.json)
    private val subor get() = File(sk.alexia.ai.Platforma.priecinok, "kalendar.json")

    @Synchronized fun zapisy(): List<Zapis> = runCatching {
        val a = JSONArray(subor.readText())
        (0 until a.length()).map { a.getJSONObject(it) }.map {
            Zapis(it.getString("uid"), it.getLong("cas"), it.getString("nazov"), it.optBoolean("celyDen"), it.optLong("prip"), it.optLong("kalId", -1L), it.optInt("verzia"))
        }
    }.getOrDefault(emptyList())

    @Synchronized private fun uloz(l: List<Zapis>) {
        val hranica = System.currentTimeMillis() - 2 * 86_400_000L
        val a = JSONArray(); l.filter { it.cas > hranica }.sortedBy { it.cas }.forEach { a.put(it.json()) }
        runCatching { subor.writeText(a.toString()) }
    }

    @Synchronized fun nahrad(z: Zapis) = uloz(zapisy().filter { it.uid != z.uid } + z)
    @Synchronized private fun vymaz(uid: String) = uloz(zapisy().filter { it.uid != uid })

    // ---------------------------------------------------------------- príkazy

    private val ZAPIS = Regex("^/(?:zap[ií]s(?:a[tť])?|note|add)(?:\\s+(.*))?$", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val ZMENA = Regex("^/(?:zmena|zme[nň]|zmeni[tť]|change|edit)(?:\\s+(.*))?$", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val ZRUS = Regex("^/(?:zru[sš]|zru[sš]i[tť]|vyma[zž]|cancel|delete)(?:\\s+(.*))?$", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val ZOZNAM = Regex("^/(?:kalend[aá]r|pl[aá]n|calendar|agenda)\\s*$", RegexOption.IGNORE_CASE)

    /** odpoveď na príkaz, alebo null (nie je to kalendárový príkaz) */
    fun prikaz(text: String): String? {
        val t = text.trim()
        ZAPIS.find(t)?.let { return runCatching { zapis(it.groupValues[1].trim()) }.getOrElse { "⚠ " + (it.message ?: "") } }
        ZMENA.find(t)?.let { return runCatching { zmena(it.groupValues[1].trim()) }.getOrElse { "⚠ " + (it.message ?: "") } }
        ZRUS.find(t)?.let { return runCatching { zrus(it.groupValues[1].trim()) }.getOrElse { "⚠ " + (it.message ?: "") } }
        if (ZOZNAM.matches(t)) return zoznam()
        return null
    }

    private fun zapis(s: String): String {
        if (s.isBlank()) return T("kal_pomoc")
        val (datum, cas, zvysok) = datumACas(s)
        if (datum == null && cas == null) return T("kal_pomoc")
        val kedy = zaciatok(datum, cas) ?: return T("kal_minulost")
        val z = Zapis(java.util.UUID.randomUUID().toString(), kedy, zvysok.ifBlank { T("kal_bez_nazvu") }, cas == null)
        val v = runCatching { platforma?.zapis(z) }.getOrNull()
        val hotovy = nastavPripomienku(z.kopia(kalId = v?.kalId ?: -1L), v)
        nahrad(hotovy)
        return T("kal_zapisane", hotovy.nazov, popisCasu(hotovy)) + dovetok(hotovy, v)
    }

    /** „doktor na 19.12. o 9:00“, „doktor o 9:00“ (dátum ostane), „doktor na zubár“ (premenovanie) */
    private fun zmena(s: String): String {
        if (s.isBlank()) return T("kal_zmena_pomoc")
        val delenie = Regex("\\s+(?:na|->|→|to)\\s+", RegexOption.IGNORE_CASE).find(s)
        val (hladaj, nove) = if (delenie != null) s.substring(0, delenie.range.first) to s.substring(delenie.range.last + 1) else {
            val (d, c, zv) = datumACas(s); if ((d == null && c == null) || zv.isBlank()) return T("kal_zmena_pomoc")
            zv to s.replaceFirst(zv, " ")
        }
        val stary = najdi(hladaj) ?: return T("kal_nenasiel", hladaj.trim())
        val (d, c, novyNazov) = datumACas(nove)
        val povodny = LocalDateTime.ofInstant(Instant.ofEpochMilli(stary.cas), ZoneId.systemDefault())
        val datum = d ?: povodny.toLocalDate()
        val cas = c ?: if (stary.celyDen) null else povodny.toLocalTime()
        val kedy = zaciatok(datum, cas, posunut = false) ?: return T("kal_minulost")
        val nazov = if (delenie != null && d == null && c == null) nove.trim().ifBlank { stary.nazov } else novyNazov.ifBlank { stary.nazov }
        Pripomienky.odstran(stary.pripomienka)
        var z = stary.kopia(cas = kedy, nazov = nazov, celyDen = cas == null, pripomienka = 0L)
        val v = runCatching { platforma?.zmen(z) }.getOrNull()
        if (v != null && v.kalId >= 0) z = z.kopia(kalId = v.kalId)
        z = nastavPripomienku(z, v)
        nahrad(z)
        return T("kal_zmenene", z.nazov, popisCasu(z)) + dovetok(z, v)
    }

    private fun zrus(s: String): String {
        if (s.isBlank()) return T("kal_zrus_pomoc")
        val z = najdi(s) ?: return T("kal_nenasiel", s.trim())
        Pripomienky.odstran(z.pripomienka)
        val zKal = runCatching { platforma?.zrus(z) ?: false }.getOrDefault(false)
        vymaz(z.uid)
        return T("kal_zrusene", z.nazov, popisCasu(z)) + if (zKal) "\n" + T("kal_zrusene_kal") else ""
    }

    private fun zoznam(): String {
        val dni = 14
        val koniec = System.currentTimeMillis() + dni * 86_400_000L
        val od = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val sys = runCatching { platforma?.udalosti(dni) }.getOrNull()
        val moje = zapisy().filter { it.cas in od..koniec }
        val polozky = (sys ?: moje.map { Triple(it.cas, it.nazov, it.celyDen) })
            .filter { it.first in od..koniec }.distinctBy { it.first to it.second }.sortedBy { it.first }.take(30)
        if (polozky.isEmpty()) return T("kal_prazdny", dni)
        val loc = if (T.anglicky) Locale.ENGLISH else Locale.forLanguageTag("sk")
        return "📅 " + T("kal_nadpis", dni) + "\n" + polozky.joinToString("\n") { (c, n, cd) ->
            val d = LocalDateTime.ofInstant(Instant.ofEpochMilli(c), ZoneId.systemDefault())
            val den = d.dayOfWeek.getDisplayName(TextStyle.SHORT, loc) + " " + d.format(DateTimeFormatter.ofPattern(if (T.anglicky) "M/d" else "d. M."))
            "• $den" + (if (cd) "" else " " + d.format(DateTimeFormatter.ofPattern("H:mm"))) + " – $n"
        } + "\n" + T("kal_zoznam_tip")
    }

    // ---------------------------------------------------------------- pomocné

    /** najbližší buduci zápis, ktorého názov obsahuje hľadaný text (aj bez diakritiky) */
    private fun najdi(s: String): Zapis? {
        val q = bezDiakritiky(s.trim()).lowercase()
        if (q.isBlank()) return null
        val teraz = System.currentTimeMillis() - 86_400_000L
        val l = zapisy().filter { it.cas > teraz }.sortedBy { it.cas }
        return l.firstOrNull { bezDiakritiky(it.nazov).lowercase() == q }
            ?: l.firstOrNull { bezDiakritiky(it.nazov).lowercase().contains(q) }
            ?: l.firstOrNull { q.contains(bezDiakritiky(it.nazov).lowercase()) }
    }

    private fun bezDiakritiky(s: String) = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")

    /** začiatok v ms; bez dátumu dnes (alebo zajtra, ak čas už bol); null = v minulosti */
    private fun zaciatok(datum: LocalDate?, cas: LocalTime?, posunut: Boolean = true): Long? {
        val teraz = LocalDateTime.now()
        var d = datum ?: LocalDate.now()
        if (posunut && datum == null && cas != null && LocalDateTime.of(d, cas).isBefore(teraz)) d = d.plusDays(1)
        if (cas == null) return if (d.isBefore(LocalDate.now())) null else d.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val k = LocalDateTime.of(d, cas)
        return if (k.isBefore(teraz)) null else k.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    }

    /** pripomienka v appke, keď kalendár nepripomenie sám: hodinu vopred, celý deň o 8:00 */
    private fun nastavPripomienku(z: Zapis, v: Vysl?): Zapis {
        if (v?.pripomina == true) return z.kopia(pripomienka = 0L)
        val teraz = System.currentTimeMillis()
        val kedy = if (z.celyDen) z.cas + 8 * 3_600_000L else (z.cas - 3_600_000L).takeIf { it > teraz + 60_000 } ?: z.cas
        if (kedy <= teraz) return z.kopia(pripomienka = 0L)
        val text = if (z.celyDen) z.nazov else z.nazov + " – " + T("kal_o_case", LocalDateTime.ofInstant(Instant.ofEpochMilli(z.cas), ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("H:mm")))
        Pripomienky.pridaj(kedy, text)
        Nastroje.naplanuj?.invoke(kedy, text)
        return z.kopia(pripomienka = kedy)
    }

    private fun dovetok(z: Zapis, v: Vysl?): String {
        val sb = StringBuilder()
        if (v != null) sb.append("\n").append(v.text)
        if (z.pripomienka > 0) {
            val p = LocalDateTime.ofInstant(Instant.ofEpochMilli(z.pripomienka), ZoneId.systemDefault())
            sb.append("\n⏰ ").append(T("kal_pripomeniem", denSlovom(p.toLocalDate()), p.format(DateTimeFormatter.ofPattern("H:mm"))))
        }
        return sb.toString()
    }

    fun popisCasu(z: Zapis): String {
        val d = LocalDateTime.ofInstant(Instant.ofEpochMilli(z.cas), ZoneId.systemDefault())
        val den = denSlovom(d.toLocalDate())
        return if (z.celyDen) "$den (${T("kal_cely_den")})" else den + " " + T("kal_o_case", d.format(DateTimeFormatter.ofPattern("H:mm")))
    }

    private fun denSlovom(d: LocalDate): String {
        val loc = if (T.anglicky) Locale.ENGLISH else Locale.forLanguageTag("sk")
        val datum = d.format(DateTimeFormatter.ofPattern(if (T.anglicky) "MMM d, yyyy" else "d. M. yyyy", loc))
        return when (d) {
            LocalDate.now() -> T("nastroj_dnes") + " $datum"
            LocalDate.now().plusDays(1) -> T("nastroj_zajtra") + " $datum"
            else -> d.dayOfWeek.getDisplayName(TextStyle.FULL, loc) + " $datum"
        }
    }

    private val DNI = listOf(
        "pondel\\w*|monday" to DayOfWeek.MONDAY, "utor\\w*|tuesday" to DayOfWeek.TUESDAY, "stred[auy]|wednesday" to DayOfWeek.WEDNESDAY,
        "[šs]tvrt\\w*|thursday" to DayOfWeek.THURSDAY, "piat\\w*|friday" to DayOfWeek.FRIDAY, "sobot[auy]|saturday" to DayOfWeek.SATURDAY,
        "nede[lľ][auy]|sunday" to DayOfWeek.SUNDAY,
    )

    /**
     * dátum, čas a zvyšok textu: „18.12.2026 doktor o 8:00“, „v piatok o 18 doktor NZ“, „zajtra 7:30 vlak“, „2026-12-18“.
     * Chýbajúci dátum / čas = null.
     */
    fun datumACas(s: String): Triple<LocalDate?, LocalTime?, String> {
        val ic = RegexOption.IGNORE_CASE
        var z = " " + s.trim() + " "
        var datum: LocalDate? = null
        var den: DayOfWeek? = null; var buduci = false
        val dnes = LocalDate.now()
        // 18.12.2026 / 18. 12. 2026 / 18.12. / 18.12.26
        Regex("(?<![\\d:.])(\\d{1,2})\\.\\s?(\\d{1,2})\\.(?:\\s?(\\d{4}|\\d{2})(?![\\d:.]))?").find(z)?.let { r ->
            val rok = r.groupValues[3].toIntOrNull()?.let { if (it < 100) it + 2000 else it }
            runCatching { LocalDate.of(rok ?: dnes.year, r.groupValues[2].toInt(), r.groupValues[1].toInt()) }.getOrNull()?.let { x ->
                datum = if (rok == null && x.isBefore(dnes)) x.plusYears(1) else x
                z = z.removeRange(r.range).let { " $it " }
            }
        }
        if (datum == null) Regex("(?<!\\d)(\\d{4})-(\\d{1,2})-(\\d{1,2})(?!\\d)").find(z)?.let { r ->
            runCatching { LocalDate.of(r.groupValues[1].toInt(), r.groupValues[2].toInt(), r.groupValues[3].toInt()) }.getOrNull()?.let { x ->
                datum = x; z = z.removeRange(r.range).let { " $it " }
            }
        }
        if (datum == null) {
            listOf("pozajtra|day after tomorrow" to 2L, "zajtra|tomorrow" to 1L, "dnes ve[cč]er|dnes|today|tonight" to 0L).firstNotNullOfOrNull { (vz, n) ->
                Regex("(?<![\\p{L}])(?:$vz)(?![\\p{L}])", ic).find(z)?.let { it to n }
            }?.let { (r, n) -> datum = dnes.plusDays(n); z = z.removeRange(r.range).let { " $it " } }
        }
        if (datum == null) {
            for ((vz, d) in DNI) {
                val r = Regex("(?<![\\p{L}])(?:(?:v|vo|na|on|next|bud[uú]c\\w*)\\s+)?(?:$vz)(?![\\p{L}])", ic).find(z) ?: continue
                den = d; buduci = Regex("^\\s*(?:next|bud)", ic).containsMatchIn(r.value)
                z = z.removeRange(r.range).let { " $it " }
                break
            }
        }
        // čas: 8:00 / o 7.30 / o 8 / 18h / 18 hod
        var cas: LocalTime? = null
        val vzory = listOf(
            Regex("(?<![\\p{L}\\d])(?:(?:o|at|od|okolo|about)\\s+)?(\\d{1,2})[:.](\\d{2})(?!\\d)(?:\\s*(?:hod\\w*|h)(?![\\p{L}]))?", ic),
            Regex("(?<![\\p{L}\\d])(?:o|at|od|okolo|about)\\s+(\\d{1,2})(?!\\d)(?:\\s*(?:hod\\w*|h)(?![\\p{L}]))?", ic),
            Regex("(?<![\\p{L}\\d])(\\d{1,2})\\s*(?:h|hod\\w*)(?![\\p{L}])", ic),
            Regex("^\\s*(\\d{1,2})(?=\\s+\\p{L})", ic),   // „18 doktor NZ“
        )
        for (v in vzory) {
            val r = v.find(z) ?: continue
            val h = r.groupValues[1].toInt(); val m = r.groupValues.getOrNull(2)?.toIntOrNull() ?: 0
            if (h > 23 || m > 59) continue
            cas = LocalTime.of(h, m); z = z.removeRange(r.range).let { " $it " }
            break
        }
        den?.let { d ->
            var n = ((d.value - dnes.dayOfWeek.value + 7) % 7).toLong()
            if (n == 0L && (buduci || (cas != null && cas!!.isBefore(LocalTime.now())))) n = 7
            datum = dnes.plusDays(n)
        }
        val zvysok = z.replace(Regex("\\s+"), " ").trim()
            .replace(Regex("^(?:[-–:,]|že|aby|na|o|at)\\s+", ic), "").replace(Regex("\\s+(?:o|at|na|v|vo)$", ic), "")
            .trim().trim(',', '.', ':', '-', '–').trim()
        return Triple(datum, cas, zvysok)
    }
}
