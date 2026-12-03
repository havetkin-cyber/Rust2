package sk.alexia.ai

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/** jeObrazkova = žiadosť o obrázok alebo hotový obrázok v chate; jazykovému modelu sa neposiela */
class Sprava(val rola: String, text: String, val jeObrazkova: Boolean = false, obrazok: String? = null, video: String? = null) {
    var text by mutableStateOf(text)
    var obrazok by mutableStateOf(obrazok)
    /** priečinok projektu videa (obrázky + video.mp4) */
    var video by mutableStateOf(video)
    var priebeh by mutableStateOf(0f)
    var stavText by mutableStateOf("")
    /** úryvky z dokumentu pre model (nezobrazujú sa) */
    var kontext: String? = null
}

/** „uprav seed 12345 a sprav tam …“ / „edit 12345: …“ → (seed, zmena), inak null */
fun upravaObrazka(t: String): Pair<Long, String>? {
    // „/úprava seed 8234 pridaj čiapku“, „uprav 8234: …“, „zmeň seed 8234 …“, „/edit 8234 add a hat“
    val m = Regex("^\\s*/?(úprava|uprava|upraviť|upravit|uprav|úprav|zmeniť|zmenit|zmeň|zmen|edit)\\s+(obr[aá]zok\\s+)?(seed\\s*)?[:#]?\\s*(\\d{3,12})\\s*[:,.-]?\\s*(a\\s+|and\\s+)?(.+)",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).find(t) ?: return null
    val zmena = m.groupValues[6].trim().takeIf { it.isNotEmpty() } ?: return null
    return m.groupValues[4].toLong() to zmena
}

/** „/spoj seed 8234 a seed 5120: stoja spolu na ulici“ → (seed1, seed2, popis), inak null */
fun spojenieObrazkov(t: String): Triple<Long, Long, String>? {
    val m = Regex("^\\s*/?(spoj|spojiť|spojit|zlúč|zluc|zlúčiť|zlucit|combine|merge)\\s+(obr[aá]zky\\s+)?(seed\\s*)?[:#]?\\s*(\\d{3,12})\\s*(,|\\+|&|a|and|s|so|with)\\s*(seed\\s*)?[:#]?\\s*(\\d{3,12})\\s*[:,.-]?\\s*(.*)",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).find(t) ?: return null
    return Triple(m.groupValues[4].toLong(), m.groupValues[7].toLong(), m.groupValues[8].trim())
}

/** sila úpravy podľa slov: jemne = drží sa predlohy, výrazne = viac zmien */
fun silaUpravy(t: String): Float {
    // overené testom so Z-Image: 0.8 = obrázok ostane, zmena je jasne vidieť; 0.9 = výraznejšia zmena
    val x = t.lowercase()
    return when {
        listOf("jemne", "trochu", "mierne", "slightly", "drž sa", "drz sa", "predloh").any { it in x } -> 0.75f
        listOf("výrazne", "vyrazne", "úplne", "uplne", "silno", "strongly", "completely").any { it in x } -> 0.92f
        else -> 0.85f
    }
}

/** „seed 12345“ v popise obrázka → (seed, popis bez neho) */
fun seedZPopisu(p: String): Pair<Long?, String> {
    val m = Regex("(?i)\\bseed\\s*[:#]?\\s*(\\d{3,12})").find(p) ?: return null to p
    return m.groupValues[1].toLong() to p.removeRange(m.range).replace(Regex("\\s{2,}"), " ").trim().trim(',')
}

/** „sprav ai video: …“, „/aivideo …“ → popis pre video AI (Wan), inak null */
fun popisAIVidea(t: String): String? {
    val m = Regex("^\\s*(/aivideo|/ai-video|sprav(te)? ai video|vytvor ai video|ai video|video ai|make an ai video)[\\s:,]+(.+)", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).find(t)
    return m?.groupValues?.get(3)?.trim()?.takeIf { it.isNotEmpty() }
}

/** „rozhýbaj seed 12345 …“ → (seed, popis pohybu alebo "") */
fun rozhybanie(t: String): Pair<Long, String>? {
    val m = Regex("^\\s*/?(rozhýbaj|rozhybaj|animuj|animate)\\s+(obr[aá]zok\\s+)?(seed\\s*)?#?(\\d{3,12})\\s*[:,.-]?\\s*(a\\s+|and\\s+)?(.*)", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).find(t) ?: return null
    return m.groupValues[4].toLong() to m.groupValues[6].trim()
}

/** "/video …", "sprav video: …", "make a video …" → popis videa, inak null */
fun popisVidea(t: String): String? {
    val m = Regex("^\\s*(/video|sprav(te)? video|vytvor video|urob video|make a video|create a video)[\\s:,]+(.+)", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).find(t)
    return m?.groupValues?.get(3)?.trim()?.takeIf { it.isNotEmpty() }
}

/** "/obrazok mačka", "nakresli mačku", "draw a cat" → popis obrázka, inak null */
fun popisObrazka(t: String): String? {
    val m = Regex("^\\s*(/obr[aá]zok|/obr|/img|/image|nakresli|namaľuj|vytvor obr[aá]zok|draw|generate image)[\\s:,]+(.+)", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).find(t)
    return m?.groupValues?.get(2)?.trim()?.takeIf { it.isNotEmpty() }
}

enum class StavModelu { ZIADNY, NACITAVA, PRIPRAVENY, CHYBA }

/**
 * Chat s lokálnym modelom. Všetky volania llama.cpp idú cez jedno vlákno.
 * Modelu sa posiela len to, čo je v chate (+ systémový prompt, ak si ho používateľ sám nastaví).
 */
object ChatJadro {
    private val vlakno = Executors.newSingleThreadExecutor { Thread(it, "llama").apply { priority = Thread.MAX_PRIORITY } }
    private var h = 0L
    private var spustene = false
    lateinit var nastavenia: Nastavenia
        private set

    val spravy = mutableStateListOf<Sprava>()
    var stav by mutableStateOf(StavModelu.ZIADNY)
        private set
    var chyba by mutableStateOf("")
        private set
    var popisModelu by mutableStateOf("")
        private set
    var generuje by mutableStateOf(false)
        private set
    var tokenovZaSekundu by mutableStateOf(0f)
        private set
    private var nacitany: String? = null
    private var nacitanyKontext = 0
    private var nacitaneVlakna = 0

    fun init() {
        if (spustene) return
        spustene = true
        nastavenia = Nastavenia()
        Sifra.priprav()
        if (!Sifra.zamknute) nacitajChat()
        if (nastavenia.vzdialene) pripoj()
        else nastavenia.aktivnyModel?.let { if (File(it).exists()) nacitajModel(it) }
    }

    fun potrebujeZnovuNacitat() = nacitany != null &&
        (nacitanyKontext != nastavenia.kontext || nacitaneVlakna != nastavenia.vlakna)

    fun nacitajModel(cesta: String) {
        if (nastavenia.vzdialene) { nastavenia.vzdialene = false; vzdialenyModel = "" }   // vlastný model namiesto vzdialeného
        nastavenia.aktivnyModel = cesta; nastavenia.uloz()
        stav = StavModelu.NACITAVA; chyba = ""
        val ctx = nastavenia.kontext; val vl = nastavenia.vlakna
        vlakno.execute {
            if (h != 0L) { Llama.uvolni(h); h = 0L }
            val novy = Llama.nacitaj(cesta, ctx, vl)
            val chybaText = if (novy == 0L) Llama.chyba() else ""
            if (novy != 0L) nastavVzorkovanie(novy)
            val popis = if (novy != 0L) Llama.popis(novy) else ""
            h = novy
            Platforma.naHlavnom {
                if (novy != 0L) {
                    stav = StavModelu.PRIPRAVENY; popisModelu = popis
                    nacitany = cesta; nacitanyKontext = ctx; nacitaneVlakna = vl
                } else {
                    stav = StavModelu.CHYBA; chyba = chybaText; nacitany = null
                }
            }
        }
    }

    private fun nastavVzorkovanie(handle: Long) =
        Llama.vzorkovanie(handle, nastavenia.teplota, 0.9f, 40, 0.05f, 1.1f)

    fun aktualizujVzorkovanie() { vlakno.execute { if (h != 0L) nastavVzorkovanie(h) } }

    /** veľkosť práve načítaného jazykového modelu (0 = žiadny) */
    fun velkostNacitaneho(): Long = nacitany?.let { File(it).length() } ?: 0L

    fun nazovModelu(): String = if (nastavenia.vzdialene) vzdialenyModel else nacitany?.let { File(it).nameWithoutExtension } ?: ""

    // ---------------------------------------------------------------- prepojenie: model beží na inom zariadení
    var vzdialenyModel by mutableStateOf("")
        private set
    var vzdialeneMeno by mutableStateOf("")
        private set
    @Volatile private var zastavitVzdialene = false

    /** pripojí sa k inému zariadeniu (adresa a PIN z nastavení) */
    fun pripoj() {
        val n = nastavenia
        if (n.vzdialenaAdresa.isBlank()) { stav = StavModelu.CHYBA; chyba = T("siet_bez_adresy"); return }
        stav = StavModelu.NACITAVA; chyba = ""
        Thread {
            val r = runCatching { Klient.info(n.vzdialenaAdresa, n.vzdialenyPin) }
            Platforma.naHlavnom {
                if (!n.vzdialene) return@naHlavnom
                r.onSuccess { i ->
                    vzdialenyModel = i.model; vzdialeneMeno = i.meno
                    if (i.pripraveny) { stav = StavModelu.PRIPRAVENY; popisModelu = "${i.meno} · ${i.model}" }
                    else { stav = StavModelu.CHYBA; chyba = T("siet_bez_modelu", i.meno) }
                }
                r.onFailure { stav = StavModelu.CHYBA; chyba = T("siet_nepripojene", it.message ?: "") }
            }
        }.start()
    }

    /** prepne medzi vlastným modelom a modelom na inom zariadení */
    fun nastavVzdialene(zapnut: Boolean) {
        if (generuje) zastav()
        nastavenia.vzdialene = zapnut; nastavenia.uloz()
        if (zapnut) {
            vlakno.execute { if (h != 0L) { Llama.uvolni(h); h = 0L } }
            nacitany = null; pripoj()
        } else {
            vzdialenyModel = ""; stav = StavModelu.ZIADNY; popisModelu = ""
            nastavenia.aktivnyModel?.let { if (File(it).exists()) nacitajModel(it) }
        }
    }


    // ---------------------------------------------------------------- AI napíše presný anglický prompt (obrázok / video)

    private fun systemPrePrompt(video: Boolean) = if (!video)
        "You are an expert prompt writer for AI image generators (FLUX). The user gives a short idea, often in Slovak. " +
        "Reply with ONLY one detailed English image prompt: one paragraph, 70-130 words, no quotes, no title, no explanations, no lists. " +
        "Start with the shot type and medium, e.g. 'Cinematic portrait photograph of...'. Describe precisely and concretely: the subject " +
        "(an adult, face shape, skin, eyes, makeup, expression, hair color, length and style), clothing and accessories with materials, colors and details, " +
        "pose, background and setting, lighting, camera or lens, and realism (realistic skin and fabric textures, sharp focus). " +
        "Keep every detail the user asked for and invent fitting details for the rest. " +
        "Never write sexual content, nudity or anything explicit; people are adults, fully clothed and shown in a non-sexual way."
    else
        "You are an expert prompt writer for the Wan 2.2 AI video model. The user gives a short idea, often in Slovak. " +
        "Reply with ONLY one English video prompt: one paragraph, 40-90 words, no quotes, no explanations. " +
        "Briefly describe the scene and subject, then the motion clearly: one or two simple actions with words like slowly and gently, " +
        "natural details (hair moving, breathing, blinking), the camera (static camera or the camera slowly pushes in), and end with " +
        "'smooth natural motion, realistic'. Never write sexual content, nudity or anything explicit."

    /** odpoveď malého modelu očistí na jeden odsek bez úvodzoviek a nadpisov */
    internal fun ocistiPrompt(t: String): String {
        var s = t.replace(Regex("<think>[\\s\\S]*?</think>"), "").trim()
        s = s.lines().map { it.trim() }.filter { it.isNotEmpty() }
            .filterNot { it.endsWith(":") && it.length < 40 }
            .joinToString(" ")
        s = s.replace(Regex("^(\\*\\*)?(prompt|image prompt|video prompt)(\\*\\*)?\\s*:\\s*", RegexOption.IGNORE_CASE), "")
        return s.trim().trim('"', '“', '”', '\'', '`').trim()
    }

    var pisePrompt by mutableStateOf(false)
        private set

    /** z krátkeho nápadu (aj po slovensky) napíše presný anglický prompt; [hotovo] dostane prompt alebo null + chybu */
    fun napisPrompt(napad: String, video: Boolean, hotovo: (String?, String) -> Unit) {
        if (pisePrompt || napad.isBlank()) return
        if (nacitany == null && (nastavenia.aktivnyModel == null || !File(nastavenia.aktivnyModel!!).exists())) { hotovo(null, T("prompt_bez_modelu")); return }
        if (generuje) { hotovo(null, T("prompt_chat_pise")); return }
        pisePrompt = true
        // grafika patrí vždy len jednej AI: obrázkový / video model ide preč, kým chat píše prompt, potom sa vráti
        val obrModel = ObrazkyJadro.nacitanyModel()
        if (obrModel != null) ObrazkyJadro.uvolniPamat()
        obnov()   // model sa načíta, ak bol uvoľnený (beží na rovnakom vlákne, takže generovanie počká)
        Thread {
            val sb = StringBuilder()
            val e = runCatching {
                generujPreSiet(listOf("system" to systemPrePrompt(video), "user" to napad.trim()), 400) { b -> sb.append(String(b, Charsets.UTF_8)); true }
            }.getOrElse { it.message ?: "chyba" }
            val vysledok = ocistiPrompt(sb.toString())
            Platforma.naHlavnom {
                pisePrompt = false
                // grafika patrí obrázkovému modelu – chatový model ide preč (inak Klein/FLUX nemá miesto na textový kodér)
                uvolniPamat(pockat = true)
                obrModel?.let { ObrazkyJadro.nacitaj(it, uvolnitChat = false) }
                if (vysledok.isNotBlank()) hotovo(vysledok, "") else hotovo(null, e ?: T("prompt_nepodarilo"))
            }
        }.start()
    }

    /** pre server: vygeneruje odpoveď cudziemu zariadeniu; vráti null alebo text chyby */
    fun generujPreSiet(spravy: List<Pair<String, String>>, maxTok: Int, kus: (ByteArray) -> Boolean): String? {
        val sys = nastavenia.systemSJazykom()
        return vlakno.submit<String?> {
            if (h == 0L) return@submit T("siet_server_bez_modelu")
            nastavLoryChatu(h)
            val historia = spravy.toMutableList()
            var v: Int
            while (true) {
                val zoznam = (if (sys.isNotEmpty() && historia.none { it.first == "system" }) listOf("system" to sys) else emptyList()) + historia
                v = Llama.generuj(h, zoznam.map { it.first }.toTypedArray(), zoznam.map { it.second }.toTypedArray(), maxTok) { b -> kus(b) }
                if (v == -2 && historia.size > 1) { historia.removeAt(0); if (historia.firstOrNull()?.first == "assistant") historia.removeAt(0); continue }
                break
            }
            when (v) { -1 -> Llama.chyba(); -2 -> T("siet_dlha"); else -> null }
        }.get()
    }

    fun posli(text: String, obrazok: Boolean = false, video: Boolean = false) {
        if (text.isBlank()) return
        // kalendár: /zapis, /zmena, /zrus, /kalendar – odpovie hneď, model netreba
        if (!obrazok && !generuje) Kalendar.prikaz(text)?.let { o ->
            spravy += Sprava("user", text.trim()); spravy += Sprava("assistant", o); ulozChat(); Hlas.poOdpovedi(o); return
        }
        popisAIVidea(text)?.let { natocAI(text.trim(), it); return }
        rozhybanie(text)?.let { (seed, pohyb) -> rozhybaj(text.trim(), seed, pohyb); return }
        val popisV = if (video) text.trim() else popisVidea(text)
        if (popisV != null) { natoc(text.trim(), popisV); return }
        spojenieObrazkov(text)?.let { (a, b, popis) -> spoj(text.trim(), a, b, popis); return }
        upravaObrazka(text)?.let { (seed, zmena) -> uprav(text.trim(), seed, zmena); return }
        val popis = if (obrazok) text.trim() else popisObrazka(text)
        if (popis != null) { nakresli(text.trim(), popis); return }
        // pamäť a pripomienky odpovedia hneď, model netreba
        if (!generuje) (Pamat.prikaz(text) ?: (if (nastavenia.nastroje) Nastroje.priamaOdpoved(text) else null))?.let { o ->
            spravy += Sprava("user", text.trim()); spravy += Sprava("assistant", o); ulozChat(); Hlas.poOdpovedi(o); return
        }
        if (generuje || stav != StavModelu.PRIPRAVENY) return
        Pamat.vsimniSi(text)
        spravy += Sprava("user", text.trim()).apply { kontext = Dokumenty.kontextPreOtazku(text, nastavenia.kontext) }
        generuj()
    }

    /** obrázok priamo v chate – kreslí ho obrázkový model (Obrázky) */
    /** rozhýbe obrázok z appky (Wan 2.2) */
    private fun rozhybaj(text: String, seed: Long, pohyb: String) {
        if (ObrazkyJadro.generuje || VideoJadro.pracuje) return
        spravy += Sprava("user", text, jeObrazkova = true)
        val odpoved = Sprava("assistant", "", jeObrazkova = true); spravy += odpoved
        if (nastavenia.vzdialene) { odpoved.text = "⚠ " + T("video_vzdialene"); ulozChat(); return }
        if (Podpis.zakazane(pohyb)) { odpoved.text = "⚠ " + T("upr_zakazane"); ulozChat(); return }
        val f = ObrazkyJadro.najdiPodlaSeedu(seed) ?: run { odpoved.text = "⚠ " + T("upr_nenajdene", seed); ulozChat(); return }
        val popis = listOf(ObrazkyJadro.popisObrazka(f).orEmpty(), pohyb.ifBlank { "natural subtle motion, cinematic" }).filter { it.isNotBlank() }.joinToString(", ")
        odpoved.stavText = T("vai_tvorim")
        ObrazkyJadro.natocAI(popis, null, f) { v, e ->
            if (v != null) { odpoved.video = v.path; odpoved.obrazok = v.path.removeSuffix(".mp4") + ".png" } else odpoved.text = "⚠ $e"
            odpoved.stavText = ""
            ulozChat()
        }
    }

    /** video AI (Wan) priamo v chate */
    private fun natocAI(text: String, popis: String) {
        if (ObrazkyJadro.generuje || VideoJadro.pracuje) return
        spravy += Sprava("user", text, jeObrazkova = true)
        val odpoved = Sprava("assistant", "", jeObrazkova = true); spravy += odpoved
        if (nastavenia.vzdialene) { odpoved.text = "⚠ " + T("video_vzdialene"); ulozChat(); return }
        odpoved.stavText = T("vai_tvorim")
        val o = ObrazkyJadro
        val cezObrazok = nastavenia.videoCezObrazok && o.i2vSada() != null && o.obrazkovaPreVideo() != null
        if (cezObrazok) {
            o.natocCezObrazok(popis, null) { f, e ->
                if (f != null) { odpoved.video = f.path; odpoved.obrazok = f.path.removeSuffix(".mp4") + ".png" } else odpoved.text = "⚠ $e"
                odpoved.stavText = ""
                ulozChat()
            }
            return
        }
        ObrazkyJadro.natocAI(popis, null) { f, e ->
            if (f != null) { odpoved.video = f.path; odpoved.obrazok = f.path.removeSuffix(".mp4") + ".png" } else odpoved.text = "⚠ $e"
            odpoved.stavText = ""
            ulozChat()
        }
    }

    /** krátke video z obrázkov priamo v chate */
    private fun natoc(text: String, popis: String) {
        if (ObrazkyJadro.generuje || VideoJadro.pracuje) return
        spravy += Sprava("user", text, jeObrazkova = true)
        val odpoved = Sprava("assistant", "", jeObrazkova = true); spravy += odpoved
        if (nastavenia.vzdialene) { odpoved.text = "⚠ " + T("video_vzdialene"); ulozChat(); return }
        odpoved.stavText = T("video_zacinam")
        VideoJadro.vytvor(popis, { t, p -> odpoved.stavText = t; odpoved.priebeh = p }) { proj, e ->
            if (proj != null) { odpoved.video = proj.dir.path; odpoved.obrazok = proj.obrazky.firstOrNull()?.path }
            else odpoved.text = "⚠ $e"
            ulozChat()
        }
    }

    /** úprava obrázka vytvoreného v appke podľa jeho seedu */
    private fun uprav(text: String, seed: Long, zmena: String) {
        if (ObrazkyJadro.generuje) return
        spravy += Sprava("user", text, jeObrazkova = true)
        val odpoved = Sprava("assistant", "", jeObrazkova = true); spravy += odpoved
        if (nastavenia.vzdialene) { odpoved.text = "⚠ " + T("upr_vzdialene"); ulozChat(); return }
        odpoved.stavText = T("upr_prekladam")
        // príkaz po slovensky → krátky anglický pokyn (obrázkové modely rozumejú hlavne angličtine)
        prelozUpravu(zmena) { en ->
            odpoved.stavText = T("upr_kreslim")
            ObrazkyJadro.upravDoChatu(seed, en, silaUpravy(text)) { f, e ->
                odpoved.stavText = ""
                if (f != null) odpoved.obrazok = f.path else odpoved.text = "⚠ $e"
                ulozChat()
            }
        }
    }

    /** spojí dve postavy z obrázkov appky do jedného obrázka (FLUX.3 Klein) */
    private fun spoj(text: String, s1: Long, s2: Long, popis: String) {
        if (ObrazkyJadro.generuje) return
        spravy += Sprava("user", text, jeObrazkova = true)
        val odpoved = Sprava("assistant", "", jeObrazkova = true); spravy += odpoved
        if (nastavenia.vzdialene) { odpoved.text = "⚠ " + T("upr_vzdialene"); ulozChat(); return }
        odpoved.stavText = T("upr_prekladam")
        val dalej: (String) -> Unit = { en ->
            odpoved.stavText = T("spoj_kreslim")
            ObrazkyJadro.spojDoChatu(s1, s2, en) { f, e ->
                odpoved.stavText = ""
                if (f != null) odpoved.obrazok = f.path else odpoved.text = "⚠ $e"
                ulozChat()
            }
        }
        if (popis.isBlank()) dalej("") else prelozUpravu(popis, dalej)
    }

    /**
     * Úprava „pridaj čiapku“ → „Add a hat on her head.“ cez chatový model (ak je k dispozícii).
     * Anglický pokyn alebo bez chatového modelu sa nechá tak, ako je.
     */
    fun prelozUpravu(zmena: String, hotovo: (String) -> Unit) {
        val anglicky = zmena.all { it.code < 128 } &&
            Regex("\\b(add|make|change|remove|put|give|replace|turn|with|her|his|the)\\b", RegexOption.IGNORE_CASE).containsMatchIn(zmena)
        val mamModel = nacitany != null || nastavenia.aktivnyModel?.let { File(it).exists() } == true
        if (anglicky || !mamModel || generuje || pisePrompt || nastavenia.vzdialene) { hotovo(zmena); return }
        pisePrompt = true
        Thread {
            val sb = StringBuilder()
            runCatching {
                if (!cakajNaModel(120)) return@runCatching
                generujPreSiet(listOf("system" to SYS_UPRAVA, "user" to zmena.trim()), 120) { b -> sb.append(String(b, Charsets.UTF_8)); true }
            }
            val v = ocistiPrompt(sb.toString()).lines().firstOrNull { it.isNotBlank() }.orEmpty().trim()
            Platforma.naHlavnom {
                pisePrompt = false
                uvolniPamat()   // grafika patrí obrázkovému modelu
                hotovo(if (v.length in 3..300) v else zmena)
            }
        }.start()
    }

    private const val SYS_UPRAVA = "You turn a short image edit request (often in Slovak) into one short, clear English instruction for an image editing model. " +
        "Reply with the instruction only, no quotes, no explanation. Examples: 'pridaj jej čiapku' -> 'Add a beanie hat on her head.' " +
        "'daj jej červené vlasy' -> 'Change her hair color to red.' 'nech sa usmieva' -> 'Make her smile.'"

    private fun nakresli(text: String, popisCely: String) {
        val (seed, popis) = seedZPopisu(popisCely)
        if (ObrazkyJadro.generuje) return
        spravy += Sprava("user", text, jeObrazkova = true)
        val odpoved = Sprava("assistant", "", jeObrazkova = true); spravy += odpoved
        if (nastavenia.vzdialene) {
            ObrazkyJadro.nakresliNaDialku(nastavenia.vzdialenaAdresa, nastavenia.vzdialenyPin, popis) { f, e ->
                if (f != null) odpoved.obrazok = f.path else odpoved.text = "⚠ $e"
                ulozChat()
            }
            return
        }
        ObrazkyJadro.nakresliDoChatu(popis, seed) { f, e ->
            if (f != null) odpoved.obrazok = f.path else odpoved.text = "⚠ $e"
            ulozChat()
        }
    }

    /** znova vygeneruje poslednú odpoveď */
    fun znova() {
        if (generuje || stav != StavModelu.PRIPRAVENY) return
        val p = spravy.lastOrNull() ?: return
        if (p.jeObrazkova) return
        if (p.rola == "assistant") spravy.removeAt(spravy.lastIndex)
        if (spravy.lastOrNull()?.rola == "user") generuj()
    }

    /** nástroje (čas, výpočet, počasie, web): výsledok sa pridá k poslednej otázke; beží mimo hlavného vlákna */
    private fun pridajNastroje(otazka: String?, odpoved: Sprava, historia: MutableList<Pair<String, String>>) {
        if (otazka == null || !nastavenia.nastroje || historia.isEmpty()) return
        Nastroje.stav(otazka)?.let { s -> Platforma.naHlavnom { if (odpoved.text.isEmpty()) odpoved.text = s } }
        val k = runCatching { Nastroje.kontext(otazka, nastavenia.nastrojeWeb) }.getOrNull()
        val cakaj = java.util.concurrent.CountDownLatch(1)
        Platforma.naHlavnom { odpoved.text = ""; cakaj.countDown() }
        cakaj.await(2, java.util.concurrent.TimeUnit.SECONDS)
        if (k != null) { val (r, q) = historia.last(); historia[historia.lastIndex] = r to (k + "\n\n" + T("nastroj_otazka") + " " + q) }
    }

    private fun generuj() {
        val bez = spravy.filter { !it.jeObrazkova }
        // úryvky z dokumentu len pri poslednej otázke (staršie by zbytočne zaberali pamäť)
        val historia = bez.mapIndexed { i, it -> it.rola to (if (i == bez.lastIndex && it.kontext != null) it.kontext + "\n\n" + T("dok_otazka") + " " + it.text else it.text) }.toMutableList()
        val sys = listOf(nastavenia.systemSJazykom(), Pamat.prompt()).filter { it.isNotEmpty() }.joinToString("\n\n")
        val otazka = bez.lastOrNull()?.takeIf { it.rola == "user" }?.text
        val odpoved = Sprava("assistant", ""); spravy += odpoved
        generuje = true; tokenovZaSekundu = 0f
        val maxTok = nastavenia.maxTokenov
        if (nastavenia.vzdialene) {
            zastavitVzdialene = false
            val adr = nastavenia.vzdialenaAdresa; val pin = nastavenia.vzdialenyPin
            val zoznam = { (if (sys.isNotEmpty()) listOf("system" to sys) else emptyList()) + historia }
            Thread {
                pridajNastroje(otazka, odpoved, historia)
                val zaciatok = System.nanoTime(); var kusov = 0
                val e = Klient.chat(adr, pin, zoznam(), maxTok) { t ->
                    kusov++
                    Platforma.naHlavnom {
                        odpoved.text += t
                        val s = (System.nanoTime() - zaciatok) / 1e9f
                        if (s > 0.5f) tokenovZaSekundu = kusov / s
                    }
                    !zastavitVzdialene
                }
                Platforma.naHlavnom {
                    generuje = false
                    if (e != null && odpoved.text.isEmpty()) odpoved.text = "⚠ $e"
                    ulozChat()
                    Hlas.poOdpovedi(odpoved.text)
                }
            }.start()
            return
        }
        vlakno.execute {
            pridajNastroje(otazka, odpoved, historia)
            nastavLoryChatu(h)
            val zaciatok = System.nanoTime(); var tokenov = 0
            var vysledok: Int
            while (true) {
                val zoznam = (if (sys.isNotEmpty()) listOf("system" to sys) else emptyList()) + historia
                vysledok = Llama.generuj(h, zoznam.map { it.first }.toTypedArray(), zoznam.map { it.second }.toTypedArray(), maxTok) { b ->
                    val kus = String(b, Charsets.UTF_8); tokenov++
                    Platforma.naHlavnom {
                        odpoved.text += kus
                        val s = (System.nanoTime() - zaciatok) / 1e9f
                        if (s > 0.5f) tokenovZaSekundu = tokenov / s
                    }
                    true
                }
                // dlhý rozhovor: zabudne najstaršie správy (ponechá poslednú otázku)
                if (vysledok == -2 && historia.size > 1) { historia.removeAt(0); if (historia.firstOrNull()?.first == "assistant") historia.removeAt(0); continue }
                break
            }
            val chybaText = when (vysledok) { -1 -> Llama.chyba(); -2 -> "Správa je dlhšia ako pamäť modelu (kontext) – zvýš ho v nastaveniach."; else -> "" }
            Platforma.naHlavnom {
                generuje = false
                if (chybaText.isNotEmpty() && odpoved.text.isEmpty()) odpoved.text = "⚠ $chybaText"
                ulozChat()
                Hlas.poOdpovedi(odpoved.text)
            }
        }
    }

    fun zastav() { zastavitVzdialene = true; if (h != 0L) Llama.zastav(h) }

    /** uvoľní jazykový model z pamäte (napr. pri tvorbe obrázkov); znova sa načíta pri návrate do chatu */
    /** [pockat] = počká, kým je grafika naozaj voľná (pred kreslením obrázka) */
    fun uvolniPamat(pockat: Boolean = false) {
        if (nastavenia.vzdialene) return   // model je na inom zariadení – tu nič nezaberá
        if (generuje) zastav()
        val f = vlakno.submit { if (h != 0L) { Llama.uvolni(h); h = 0L } }
        if (pockat) runCatching { f.get(20, java.util.concurrent.TimeUnit.SECONDS) }
        nacitany = null; popisModelu = ""
        if (stav != StavModelu.CHYBA) stav = StavModelu.ZIADNY
    }

    /** po návrate do chatu znova načíta posledný model */
    /** načíta chatový model (ak treba) a počká, kým je pripravený – volať len z vlákna na pozadí */
    fun cakajNaModel(sekund: Int = 180): Boolean {
        if (nacitany != null && stav == StavModelu.PRIPRAVENY) return true
        Platforma.naHlavnom { obnov() }
        repeat(sekund * 4) {
            if (nacitany != null && stav == StavModelu.PRIPRAVENY) return true
            if (stav == StavModelu.CHYBA) return false
            Thread.sleep(250)
        }
        return false
    }

    fun obnov() {
        if (nastavenia.vzdialene) { if (stav != StavModelu.PRIPRAVENY && stav != StavModelu.NACITAVA) pripoj(); return }
        val m = nastavenia.aktivnyModel ?: return
        if (nacitany == null && stav != StavModelu.NACITAVA && File(m).exists()) nacitajModel(m)
    }

    fun novyChat() {
        zastav()
        spravy.clear(); Historia.novy()
        vlakno.execute { if (h != 0L) Llama.zabudni(h) }
    }

    fun zmazModel(f: File) {
        if (nacitany == f.path) {
            vlakno.execute { if (h != 0L) { Llama.uvolni(h); h = 0L } }
            nacitany = null; stav = StavModelu.ZIADNY; popisModelu = ""
            nastavenia.aktivnyModel = null; nastavenia.uloz()
        }
        vlakno.execute { f.delete() }
    }

    fun jeAktivny(f: File) = nacitany == f.path

    // --- chat sa ukladá do súboru appky, aby prežil zatvorenie ---
    /** história: zašifrovaný rozhovor (pozri Historia) */
    /** LoRA adaptéry pre chatový model (kategória „chat“); chyba sa ukáže raz */
    private var poslednaChybaLory = ""
    private fun nastavLoryChatu(h: Long) {
        val (c, s) = Lory.poleChatu(nacitany)
        val e = runCatching { Llama.nastavLory(h, c, s) }.getOrElse { it.message ?: "" }
        if (e.isNotBlank() && e != poslednaChybaLory) Platforma.naHlavnom { Platforma.oznam("⚠ " + e.trim()) }
        poslednaChybaLory = e
    }

    private fun ulozChat() {
        val a = JSONArray(); spravy.forEach { a.put(JSONObject().put("r", it.rola).put("t", it.text).put("k", it.jeObrazkova).apply { it.obrazok?.let { o -> put("o", o) }; it.video?.let { v -> put("v", v) } }) }
        Historia.uloz(Historia.aktualne, a)
        if (nastavenia.aktualnyChat != Historia.aktualne) { nastavenia.aktualnyChat = Historia.aktualne; nastavenia.uloz() }
    }

    private fun nacitajChat() {
        Historia.nacitaj(nastavenia.aktualnyChat)
        zobraz(Historia.aktualne)
    }

    private fun zobraz(id: String) {
        spravy.clear()
        val a = Historia.obsah(id) ?: return
        for (i in 0 until a.length()) a.getJSONObject(i).let { spravy += Sprava(it.getString("r"), it.getString("t"), it.optBoolean("k"), Platforma.cesta(it.optString("o").ifEmpty { null }), Platforma.cesta(it.optString("v").ifEmpty { null })) }
    }

    /** po zadaní hesla načíta históriu */
    fun odomkni(heslo: String): Boolean = Sifra.odomkni(heslo).also { if (it) nacitajChat() }

    /** otvorí rozhovor z histórie */
    fun otvor(id: String) {
        if (id == Historia.aktualne) return
        zastav()
        Historia.prepni(id); nastavenia.aktualnyChat = id; nastavenia.uloz()
        zobraz(id)
        vlakno.execute { if (h != 0L) Llama.zabudni(h) }
    }

    fun zmazChat(id: String) {
        Historia.zmaz(id)
        if (id == Historia.aktualne) novyChat()
    }
}
