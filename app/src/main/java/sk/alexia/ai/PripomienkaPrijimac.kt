package sk.alexia.ai

import android.Manifest
import android.app.Activity
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build

/** pripomienky z chatu: Android budík → upozornenie (aj keď je appka zavretá); po reštarte mobilu sa znova naplánujú */
class PripomienkaPrijimac : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action == Intent.ACTION_BOOT_COMPLETED) { nastav(c); Pripomienky.obnov(); return }
        val text = i.getStringExtra("text") ?: return
        val cas = i.getLongExtra("cas", 0L)
        if (cas != 0L && Pripomienky.zoznam().none { it.first == cas }) return   // zrušená alebo zmenená cez /zrus, /zmena
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(KANAL, T("pripomienka_nadpis"), NotificationManager.IMPORTANCE_HIGH))
        val otvor = PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = android.app.Notification.Builder(c, KANAL)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle(T("pripomienka_nadpis")).setContentText(text)
            .setStyle(android.app.Notification.BigTextStyle().bigText(text))
            .setAutoCancel(true).setContentIntent(otvor).build()
        runCatching { nm.notify((cas % Int.MAX_VALUE).toInt(), n) }
        if (cas != 0L) Pripomienky.odstran(cas)
    }

    companion object {
        private const val KANAL = "pripomienky"

        /** zaregistruje plánovač pre Nastroje (volá sa pri štarte appky) */
        fun nastav(c: Context) {
            val app = c.applicationContext
            Nastroje.naplanuj = { cas, text ->
                val am = app.getSystemService(AlarmManager::class.java)
                val i = Intent(app, PripomienkaPrijimac::class.java).putExtra("text", text).putExtra("cas", cas)
                val pi = PendingIntent.getBroadcast(app, (cas % Int.MAX_VALUE).toInt(), i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                // presný čas, ak to systém dovolí; inak približne (pár minút)
                if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, cas, pi)
                else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, cas, pi)
            }
        }

        /** Android 13+: povolenie upozornení (pýta sa až pri prvej pripomienke) */
        fun povolenie(a: Activity) {
            if (Build.VERSION.SDK_INT >= 33 && a.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                a.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 77)
        }
    }
}
