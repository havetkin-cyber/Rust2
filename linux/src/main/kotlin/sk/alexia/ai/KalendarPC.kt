package sk.alexia.ai

import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * Kalendár na PC (Windows aj Linux): každý zápis z chatu je súbor .ics, ktorý sa otvorí v kalendári počítača
 * (Outlook, Kalendár Windows, Thunderbird, GNOME/KDE kalendár…). Zmena pošle ten istý zápis s vyššou verziou
 * (kalendár ho prepíše), zrušenie pošle zrušenie. Všetky zápisy sú aj v jednom súbore Alexia.ics
 * (Dokumenty/Alexia AI/Kalendár) – dá sa naň napojiť napr. Thunderbird. Pripomína appka (hodinu vopred).
 */
object KalendarPC : Kalendar.Platforma {
    private val priecinok get() = File(Platforma.dokumenty, "Alexia AI/Kalendar").apply { mkdirs() }

    fun nastav() { Kalendar.platforma = this }

    private val UTC = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC)
    private val DEN = DateTimeFormatter.ofPattern("yyyyMMdd")

    private fun esc(s: String) = s.replace("\\", "\\\\").replace(";", "\\;").replace(",", "\\,").replace("\n", "\\n")

    private fun udalost(z: Kalendar.Zapis, zrusena: Boolean): String {
        val sb = StringBuilder()
        sb.append("BEGIN:VEVENT\r\nUID:${z.uid}@alexia-ai\r\nSEQUENCE:${z.verzia}\r\nDTSTAMP:${UTC.format(Instant.now())}\r\n")
        if (z.celyDen) {
            val d = Instant.ofEpochMilli(z.cas).atZone(ZoneId.systemDefault()).toLocalDate()
            sb.append("DTSTART;VALUE=DATE:${DEN.format(d)}\r\nDTEND;VALUE=DATE:${DEN.format(d.plusDays(1))}\r\n")
        } else {
            sb.append("DTSTART:${UTC.format(Instant.ofEpochMilli(z.cas))}\r\nDTEND:${UTC.format(Instant.ofEpochMilli(z.cas + 3_600_000L))}\r\n")
        }
        sb.append("SUMMARY:${esc(z.nazov)}\r\nDESCRIPTION:Alexia AI\r\n")
        if (zrusena) sb.append("STATUS:CANCELLED\r\n")
        else if (!z.celyDen) sb.append("BEGIN:VALARM\r\nACTION:DISPLAY\r\nDESCRIPTION:${esc(z.nazov)}\r\nTRIGGER:-PT1H\r\nEND:VALARM\r\n")
        sb.append("END:VEVENT\r\n")
        return sb.toString()
    }

    private fun kalendar(udalosti: String, metoda: String) =
        "BEGIN:VCALENDAR\r\nVERSION:2.0\r\nPRODID:-//Alexia AI//SK\r\nCALSCALE:GREGORIAN\r\nMETHOD:$metoda\r\n$udalosti" + "END:VCALENDAR\r\n"

    private fun meno(z: Kalendar.Zapis): String {
        val d = Instant.ofEpochMilli(z.cas).atZone(ZoneId.systemDefault())
        return d.format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HHmm")) + "_" + z.nazov.replace(Regex("[^\\p{L}\\p{N} _-]"), "_").take(40).trim() + ".ics"
    }

    /** spoločný súbor so všetkými budúcimi zápismi (po každej zmene nanovo) */
    private fun spolocny(okrem: String? = null, plus: Kalendar.Zapis? = null) {
        val l = Kalendar.zapisy().filter { it.uid != okrem && it.uid != plus?.uid } + listOfNotNull(plus)
        runCatching { File(priecinok, "Alexia.ics").writeText(kalendar(l.sortedBy { it.cas }.joinToString("") { udalost(it, false) }, "PUBLISH")) }
    }

    /** otvorí .ics v kalendári počítača (mimo hlavného vlákna); keď nejde, povie kde je súbor */
    private fun otvor(f: File) {
        Thread {
            val ok = runCatching {
                if (Platforma.jeWindows) java.awt.Desktop.getDesktop().open(f)
                else check(ProcessBuilder("xdg-open", f.path).redirectErrorStream(true).start().waitFor() == 0)
            }.isSuccess
            if (!ok) Platforma.oznam(T("kal_ics_bez", f.parentFile.path))
        }.apply { isDaemon = true }.start()
    }

    private fun uloz(z: Kalendar.Zapis, zrusena: Boolean): File {
        priecinok.listFiles()?.filter { it.name != "Alexia.ics" && it.readText().contains("UID:${z.uid}@") }?.forEach { it.delete() }
        val f = File(priecinok, (if (zrusena) "ZRUSENE_" else "") + meno(z))
        f.writeText(kalendar(udalost(z, zrusena), if (zrusena) "CANCEL" else "PUBLISH"))
        return f
    }

    override fun zapis(z: Kalendar.Zapis): Kalendar.Vysl {
        val f = uloz(z, false); spolocny(plus = z); otvor(f)
        return Kalendar.Vysl(T("kal_ics", priecinok.path), false)
    }

    override fun zmen(z: Kalendar.Zapis): Kalendar.Vysl {
        val f = uloz(z, false); spolocny(plus = z); otvor(f)
        return Kalendar.Vysl(T("kal_ics_zmena"), false)
    }

    override fun zrus(z: Kalendar.Zapis): Boolean {
        val f = uloz(z, true); spolocny(okrem = z.uid); otvor(f)
        return true
    }

    override fun udalosti(dni: Int): List<Triple<Long, String, Boolean>>? = null
}
