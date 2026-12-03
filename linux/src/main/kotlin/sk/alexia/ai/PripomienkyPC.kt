package sk.alexia.ai

import java.util.Timer
import kotlin.concurrent.schedule

/**
 * Pripomienky z chatu na PC (Windows aj Linux): časovač, kým beží Alexia AI. Keď nastane čas, ukáže
 * systémové upozornenie (Linux notify-send, Windows bublina v lište) a oznam v appke, a povie ju nahlas.
 * Po spustení appky sa naplánujú znova; tie, ktoré zmeškali čas pri vypnutom PC, sa ukážu hneď.
 */
object PripomienkyPC {
    private val casovac = Timer("pripomienky", true)
    private val naplanovane = mutableSetOf<Long>()

    fun nastav() {
        Nastroje.naplanuj = { cas, text -> naplanuj(cas, text) }
        Pripomienky.zoznam().forEach { (cas, text) -> naplanuj(maxOf(cas, System.currentTimeMillis() + 3000), text, povodny = cas) }
    }

    @Synchronized private fun naplanuj(cas: Long, text: String, povodny: Long = cas) {
        if (!naplanovane.add(povodny)) return
        casovac.schedule(java.util.Date(cas)) {
            synchronized(this@PripomienkyPC) { naplanovane.remove(povodny) }
            if (Pripomienky.zoznam().none { it.first == povodny }) return@schedule   // zrušená / zmenená cez /zrus, /zmena
            Pripomienky.odstran(povodny)
            ukaz(text)
        }
    }

    private fun ukaz(text: String) {
        val nadpis = T("pripomienka_nadpis")
        Platforma.oznam("⏰ $text")
        Platforma.naHlavnom { runCatching { if (Hlas.mam()) Hlas.hovor(text) } }
        if (Platforma.jeWindows) runCatching {
            if (java.awt.SystemTray.isSupported()) {
                val lista = java.awt.SystemTray.getSystemTray()
                val obr = java.awt.image.BufferedImage(16, 16, java.awt.image.BufferedImage.TYPE_INT_ARGB)
                val ikona = java.awt.TrayIcon(obr, nadpis).apply { isImageAutoSize = true }
                lista.add(ikona)
                ikona.displayMessage(nadpis, text, java.awt.TrayIcon.MessageType.INFO)
                Timer(true).schedule(15_000) { runCatching { lista.remove(ikona) } }
            }
        } else runCatching {
            ProcessBuilder("notify-send", "-a", "Alexia AI", "-u", "critical", nadpis, text).start()
        }
    }
}
