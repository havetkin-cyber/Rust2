package sk.alexia.ai

import android.Manifest
import android.app.Activity
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import java.lang.ref.WeakReference
import java.util.TimeZone

/**
 * Systémový kalendár v mobile (Google Kalendár, Samsung…): /zapis, /zmena, /zrus z chatu sa zapíšu priamo doň
 * a kalendár pripomenie sám (hodinu vopred). Povolenie sa pýta pri prvom zápise; kým ho nedáš, pripomína appka
 * a po povolení sa čakajúce zápisy do kalendára doplnia.
 */
object KalendarAndroid : Kalendar.Platforma {
    const val KOD_POVOLENIA = 78
    private lateinit var app: Context
    private var aktivita: WeakReference<Activity>? = null

    fun nastav(a: Activity) {
        app = a.applicationContext; aktivita = WeakReference(a)
        Kalendar.platforma = this
    }

    private fun mam() = app.checkSelfPermission(Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED &&
        app.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    private fun poziadaj() {
        aktivita?.get()?.let { a -> Platforma.naHlavnom { runCatching { a.requestPermissions(arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR), KOD_POVOLENIA) } } }
    }

    /** po odpovedi na povolenie: zápisy, ktoré ešte nie sú v kalendári, sa doň doplnia */
    fun povolenieVysledok(ok: Boolean) {
        if (!ok) return
        Thread {
            var n = 0
            Kalendar.zapisy().filter { it.kalId < 0 && it.cas > System.currentTimeMillis() - 86_400_000L }.forEach { z ->
                val id = runCatching { vloz(z) }.getOrNull() ?: return@forEach
                // pripomenie kalendár – pripomienka appky sa zruší (okrem celodenných, tie kalendár nepripomína)
                val pripomina = !z.celyDen
                if (pripomina) Pripomienky.odstran(z.pripomienka)
                Kalendar.nahrad(z.kopia(kalId = id, pripomienka = if (pripomina) 0L else z.pripomienka)); n++
            }
            if (n > 0) Platforma.oznam(T("kal_doplnene", n))
        }.start()
    }

    /** kalendár, do ktorého sa zapisuje: hlavný viditeľný, do ktorého sa dá písať */
    private fun kalendar(): Pair<Long, String>? {
        val proj = arrayOf(CalendarContract.Calendars._ID, CalendarContract.Calendars.CALENDAR_DISPLAY_NAME, CalendarContract.Calendars.IS_PRIMARY, CalendarContract.Calendars.VISIBLE)
        val l = mutableListOf<Triple<Long, String, Int>>()
        app.contentResolver.query(CalendarContract.Calendars.CONTENT_URI, proj,
            "${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL} >= ${CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR}", null, null)?.use { c ->
            while (c.moveToNext()) {
                val skore = (if (c.getInt(2) == 1) 2 else 0) + (if (c.getInt(3) == 1) 1 else 0)
                l += Triple(c.getLong(0), c.getString(1) ?: "", skore)
            }
        }
        return l.maxByOrNull { it.third }?.let { it.first to it.second }
    }

    private fun hodnoty(z: Kalendar.Zapis, kal: Long?) = ContentValues().apply {
        if (kal != null) put(CalendarContract.Events.CALENDAR_ID, kal)
        put(CalendarContract.Events.TITLE, z.nazov)
        put(CalendarContract.Events.DESCRIPTION, "Alexia AI")
        if (z.celyDen) {
            // celodenná udalosť: polnoc v UTC
            val d = java.time.Instant.ofEpochMilli(z.cas).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
            val utc = d.atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli()
            put(CalendarContract.Events.DTSTART, utc); put(CalendarContract.Events.DTEND, utc + 86_400_000L)
            put(CalendarContract.Events.ALL_DAY, 1); put(CalendarContract.Events.EVENT_TIMEZONE, "UTC")
        } else {
            put(CalendarContract.Events.DTSTART, z.cas); put(CalendarContract.Events.DTEND, z.cas + 3_600_000L)
            put(CalendarContract.Events.ALL_DAY, 0); put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().id)
        }
    }

    private fun vloz(z: Kalendar.Zapis): Long? {
        val (kal, _) = kalendar() ?: return null
        val uri = app.contentResolver.insert(CalendarContract.Events.CONTENT_URI, hodnoty(z, kal)) ?: return null
        val id = ContentUris.parseId(uri)
        if (!z.celyDen) pripomen(id)
        return id
    }

    private fun pripomen(id: Long) {
        app.contentResolver.insert(CalendarContract.Reminders.CONTENT_URI, ContentValues().apply {
            put(CalendarContract.Reminders.EVENT_ID, id); put(CalendarContract.Reminders.MINUTES, 60)
            put(CalendarContract.Reminders.METHOD, CalendarContract.Reminders.METHOD_ALERT)
        })
    }

    override fun zapis(z: Kalendar.Zapis): Kalendar.Vysl? {
        if (!mam()) { poziadaj(); return Kalendar.Vysl(T("kal_povol"), false) }
        val (_, meno) = kalendar() ?: return Kalendar.Vysl(T("kal_ziadny"), false)
        val id = vloz(z) ?: return Kalendar.Vysl(T("kal_ziadny"), false)
        return Kalendar.Vysl(T(if (z.celyDen) "kal_v_kalendari_den" else "kal_v_kalendari", meno), !z.celyDen, id)
    }

    override fun zmen(z: Kalendar.Zapis): Kalendar.Vysl? {
        if (!mam()) { poziadaj(); return Kalendar.Vysl(T("kal_povol"), false) }
        if (z.kalId < 0) return zapis(z)
        val uri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, z.kalId)
        val n = app.contentResolver.update(uri, hodnoty(z, null), null, null)
        if (n == 0) return zapis(z.kopia(kalId = -1L))   // udalosť v kalendári medzitým zmazali – zapíše sa nanovo
        app.contentResolver.delete(CalendarContract.Reminders.CONTENT_URI, "${CalendarContract.Reminders.EVENT_ID} = ?", arrayOf(z.kalId.toString()))
        if (!z.celyDen) pripomen(z.kalId)
        val meno = kalendar()?.second ?: ""
        return Kalendar.Vysl(T(if (z.celyDen) "kal_v_kalendari_den" else "kal_v_kalendari", meno), !z.celyDen, z.kalId)
    }

    override fun zrus(z: Kalendar.Zapis): Boolean {
        if (z.kalId < 0 || !mam()) return false
        return app.contentResolver.delete(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, z.kalId), null, null) > 0
    }

    override fun udalosti(dni: Int): List<Triple<Long, String, Boolean>>? {
        if (!mam()) return null
        val od = java.time.LocalDate.now().atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        val doo = System.currentTimeMillis() + dni * 86_400_000L
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also { ContentUris.appendId(it, od); ContentUris.appendId(it, doo) }.build()
        val l = mutableListOf<Triple<Long, String, Boolean>>()
        app.contentResolver.query(uri, arrayOf(CalendarContract.Instances.BEGIN, CalendarContract.Instances.TITLE, CalendarContract.Instances.ALL_DAY),
            "${CalendarContract.Instances.VISIBLE} = 1", null, "${CalendarContract.Instances.BEGIN} ASC")?.use { c ->
            while (c.moveToNext() && l.size < 60) {
                val cely = c.getInt(2) == 1
                var zac = c.getLong(0)
                // celodenné sú v UTC – prepočet na miestnu polnoc
                if (cely) zac = java.time.Instant.ofEpochMilli(zac).atZone(java.time.ZoneOffset.UTC).toLocalDate().atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
                l += Triple(zac, c.getString(1) ?: "", cely)
            }
        }
        return l
    }
}
