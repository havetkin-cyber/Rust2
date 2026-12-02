package sk.alexia.ai

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Nastavenia appky. Systémový prompt je predvolene prázdny – appka modelu nič nepridáva. */
class Nastavenia(c: Context) {
    private val p = c.getSharedPreferences("nastavenia", Context.MODE_PRIVATE)

    var systemovyPrompt by mutableStateOf(p.getString("system", "") ?: "")
    var teplota by mutableFloatStateOf(p.getFloat("teplota", 0.7f))
    var kontext by mutableIntStateOf(p.getInt("kontext", 4096))
    var maxTokenov by mutableIntStateOf(p.getInt("maxTokenov", 1024))
    var vlakna by mutableIntStateOf(p.getInt("vlakna", predvoleneVlakna()))
    var aktivnyModel by mutableStateOf(p.getString("model", null))
    var aktualnyChat by mutableStateOf(p.getString("aktualnyChat", null))
    var autoAktualizacie by mutableStateOf(p.getBoolean("autoAktualizacie", true))
    var citatNahlas by mutableStateOf(p.getBoolean("citatNahlas", false))
    /** nástroje v chate (čas, výpočty, počasie, web, pripomienky) */
    var nastroje by mutableStateOf(p.getBoolean("nastroje", true))
    var nastrojeWeb by mutableStateOf(p.getBoolean("nastrojeWeb", true))
    var hlas by mutableStateOf(p.getString("hlas", "system") ?: "system")
    var hlasRychlost by mutableFloatStateOf(p.getFloat("hlasRychlost", 1f))
    var hlasVyska by mutableFloatStateOf(p.getFloat("hlasVyska", 1f))
    var hlasHrubka by mutableFloatStateOf(p.getFloat("hlasHrubka", 1f))
    var hlasPlnost by mutableFloatStateOf(p.getFloat("hlasPlnost", 0f))
    var mixA by mutableIntStateOf(p.getInt("mixA", 0))
    var mixB by mutableIntStateOf(p.getInt("mixB", 4))
    var mixPomer by mutableFloatStateOf(p.getFloat("mixPomer", 0.5f))
    /** tvar obrázka: stvorec / vyska / sirka / nahodne / vlastne (+ vlastný rozmer) */
    var obrPomer by mutableStateOf(p.getString("obrPomer", "stvorec") ?: "stvorec")
    var obrSirka by mutableIntStateOf(p.getInt("obrSirka", 768))
    var obrVyska by mutableIntStateOf(p.getInt("obrVyska", 1024))
    var jazykOdpovedi by mutableStateOf(p.getString("jazykOdpovedi", null) ?: if (java.util.Locale.getDefault().language in setOf("sk", "cs")) "sk" else "auto")
    // pozadie chatu (kópia obrázka v priečinku appky)
    var pozadieChatu by mutableStateOf(p.getString("pozadieChatu", null))
    var pozadieVerzia by mutableIntStateOf(0)
    var stmavenie by mutableIntStateOf(p.getInt("stmavenie", 60))
    // prepojenie: model beží na inom zariadení (Legion Go S, PC)
    var vzdialene by mutableStateOf(p.getBoolean("vzdialene", false))
    var vzdialenaAdresa by mutableStateOf(p.getString("vzdialenaAdresa", "") ?: "")
    var vzdialenyPin by mutableStateOf(p.getString("vzdialenyPin", "") ?: "")

    fun uloz() {
        p.edit()
            .putString("system", systemovyPrompt)
            .putFloat("teplota", teplota)
            .putInt("kontext", kontext)
            .putInt("maxTokenov", maxTokenov)
            .putInt("vlakna", vlakna)
            .putString("model", aktivnyModel)
            .putString("jazykOdpovedi", jazykOdpovedi)
            .putBoolean("citatNahlas", citatNahlas)
            .putBoolean("nastroje", nastroje)
            .putBoolean("nastrojeWeb", nastrojeWeb)
            .putString("hlas", hlas)
            .putFloat("hlasRychlost", hlasRychlost)
            .putFloat("hlasVyska", hlasVyska)
            .putFloat("hlasHrubka", hlasHrubka)
            .putFloat("hlasPlnost", hlasPlnost)
            .putInt("mixA", mixA).putInt("mixB", mixB).putFloat("mixPomer", mixPomer)
            .putString("obrPomer", obrPomer).putInt("obrSirka", obrSirka).putInt("obrVyska", obrVyska)
            .putString("aktualnyChat", aktualnyChat)
            .putBoolean("autoAktualizacie", autoAktualizacie)
            .putString("pozadieChatu", pozadieChatu)
            .putInt("stmavenie", stmavenie)
            .putBoolean("vzdialene", vzdialene)
            .putString("vzdialenaAdresa", vzdialenaAdresa)
            .putString("vzdialenyPin", vzdialenyPin)
            .apply()
    }

    /** systémový prompt + jazyk odpovedí (nastavuje používateľ; "auto" = nič nepridá) */
    fun systemSJazykom(): String {
        val j = when (jazykOdpovedi) { "sk" -> "Odpovedaj vždy po slovensky."; "en" -> "Always answer in English."; else -> "" }
        return listOf(systemovyPrompt.trim(), j).filter { it.isNotEmpty() }.joinToString("\n")
    }

    companion object {
        /** výkonné jadrá: v mobiloch býva 8 jadier, z toho 4 rýchle */
        fun predvoleneVlakna(): Int {
            // len výkonné jadrá (podľa max. frekvencie) – pomalé úsporné jadrá by model brzdili
            val f = (0 until Runtime.getRuntime().availableProcessors()).mapNotNull { i ->
                runCatching { java.io.File("/sys/devices/system/cpu/cpu$i/cpufreq/cpuinfo_max_freq").readText().trim().toLong() }.getOrNull()
            }
            if (f.size >= 4) { val max = f.max(); val rychle = f.count { it >= max * 0.7 }; if (rychle in 2..8) return rychle }
            return Runtime.getRuntime().availableProcessors().let { if (it >= 8) 4 else maxOf(1, it - 1) }
        }
    }
}
