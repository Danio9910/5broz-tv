package com.fivebroz.android.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/**
 * «كرة القدم»: leagues, clubs and fixtures the family follows, in the spirit of the
 * football apps — built on TheSportsDB's free public tier (no account, no key of ours),
 * merged with the household IPTV guide for channel + commentator.
 *
 * Data comes first from the house server (/api/football), which proxies the family's
 * own API-Football free key (100 requests/day, cached hard on the server) — live
 * scores, full tables, official scorers, lineups/events/statistics. When the key is
 * absent or the daily quota is spent, everything falls back to TheSportsDB's free
 * public tier, whose truncation the UI labels honestly. The key never ships in the
 * app. No content is copied from OneFootball/433 or any other app.
 */
object Football {

    private const val BASE = "https://www.thesportsdb.com/api/v1/json/123"
    private val LIVE_STATES = listOf("1H", "HT", "2H", "ET", "BT", "P", "LIVE", "INT")

    data class League(
        val id: Long,
        val name: String,
        val nameAr: String,
        val badge: String?,
        val country: String,
        /** Known start of a future edition, for the countdown before fixtures exist. */
        val startsAt: Long = 0,
    ) {
        val label: String get() = nameAr.ifBlank { name }
    }

    data class Team(
        val id: Long,
        val name: String,
        val nameAr: String,
        val badge: String?,
        val leagueId: Long = 0,
    ) {
        val label: String get() = nameAr.ifBlank { name }
    }

    data class Match(
        val id: Long,
        val leagueId: Long,
        val leagueName: String,
        val home: String,
        val away: String,
        val homeBadge: String?,
        val awayBadge: String?,
        val start: Long,
        val homeScore: Int?,
        val awayScore: Int?,
        val status: String,
        val venue: String,
        val round: String,
        /** API-Football fixture id when the house server supplied this match. */
        val apiId: Long = 0,
        val minute: Int = -1,
        val leagueBadge: String? = null,
        val country: String = "",
    ) {
        val finished: Boolean get() = status.uppercase() in listOf("FT", "AET", "PEN") ||
            (homeScore != null && awayScore != null &&
                status.lowercase() !in listOf("ns", "not started", "") &&
                status.uppercase() !in LIVE_STATES)
        fun isLive(now: Long = System.currentTimeMillis()): Boolean =
            status.uppercase() in LIVE_STATES ||
                (now in start until start + 130 * 60_000L && !finished)
        fun isToday(now: Long = System.currentTimeMillis()): Boolean {
            val a = Calendar.getInstance().apply { timeInMillis = now }
            val b = Calendar.getInstance().apply { timeInMillis = start }
            return a.get(Calendar.YEAR) == b.get(Calendar.YEAR) &&
                a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)
        }
    }

    data class TableRow(
        val rank: Int, val team: String, val badge: String?,
        val played: Int, val won: Int, val drawn: Int, val lost: Int,
        val goalDiff: Int, val points: Int, val form: String,
        val goalsFor: Int = -1, val goalsAgainst: Int = -1,
    )

    data class Scorer(val player: String, val team: String, val goals: Int)

    data class PlayerLine(
        val name: String, val number: Int = 0, val pos: String = "", val grid: String = "",
    )

    data class TeamLineup(
        val team: String, val formation: String = "", val color: String = "",
        val coach: String = "", val start: List<PlayerLine> = emptyList(),
        val subs: List<PlayerLine> = emptyList(),
    )

    data class MatchDetail(
        val lineup: List<String>,
        val stats: List<Pair<String, String>>,
        val events: List<String>,
        val partial: Boolean,
        val teams: List<TeamLineup> = emptyList(),
    )

    /** Arabic position label from API-Football (G/D/M/F) or TheSportsDB long names. */
    fun arabicPos(pos: String): String = when (pos.trim().lowercase()) {
        "g", "goalkeeper" -> "حارس"
        "d", "defender", "defence", "defense" -> "دفاع"
        "m", "midfielder", "midfield" -> "وسط"
        "f", "forward", "attacker", "striker" -> "هجوم"
        else -> pos.trim()
    }

    /** Surname only, whole: «S. Cissé» ← Cissé, «Salem Al-Dawsari» ← Al-Dawsari. Never a clipped fragment. */
    fun shortPlayer(name: String): String {
        val parts = name.trim().split(Regex("\\s+")).filter { it.isNotBlank() && it.trim('.').length > 1 }
        if (parts.isEmpty()) return name.trim()
        if (parts.size == 1) return parts[0]
        val last = parts.last()
        return if (last.length <= 2) parts[parts.size - 2] else last
    }

    // ---- learned channel per competition (manual linking, remembered) ----
    fun learnedChannel(leagueId: Long): Long = sp.getLong("chan.$leagueId", 0L)
    fun learnChannel(leagueId: Long, channelId: Long) {
        sp.edit().putLong("chan.$leagueId", channelId).apply()
    }

    /** Curated starting catalogue; search reaches the rest of TheSportsDB. */
    val catalogue: List<League> = listOf(
        League(4668, "Saudi-Arabian Pro League", "دوري روشن السعودي", null, "Saudi Arabia"),
        League(4328, "English Premier League", "الدوري الإنجليزي", null, "England"),
        League(4335, "Spanish La Liga", "الدوري الإسباني", null, "Spain"),
        League(4332, "Italian Serie A", "الدوري الإيطالي", null, "Italy"),
        League(4331, "German Bundesliga", "الدوري الألماني", null, "Germany"),
        League(4334, "French Ligue 1", "الدوري الفرنسي", null, "France"),
        League(4480, "UEFA Champions League", "دوري أبطال أوروبا", null, "Europe"),
        League(4481, "UEFA Europa League", "الدوري الأوروبي", null, "Europe"),
        League(4429, "FIFA World Cup", "كأس العالم", null, "World", startsAt = epoch(2026, 6, 11)),
        League(4490, "UEFA Euro", "بطولة أوروبا للمنتخبات", null, "Europe", startsAt = epoch(2028, 6, 9)),
        League(4499, "Copa America", "كوبا أمريكا", null, "South America"),
        League(4346, "American Major League Soccer", "الدوري الأمريكي", null, "USA"),
        League(4337, "Dutch Eredivisie", "الدوري الهولندي", null, "Netherlands"),
        League(4344, "Portuguese Primeira Liga", "الدوري البرتغالي", null, "Portugal"),
        League(4330, "Scottish Premiership", "الدوري الاسكتلندي", null, "Scotland"),
        League(4339, "Turkish Super Lig", "الدوري التركي", null, "Turkey"),
    )

    /** Arabic names for the clubs the family is likeliest to follow, matched by English name. */
    private val teamAr = mapOf(
        "al-hilal" to "الهلال", "al-nassr" to "النصر", "al-ittihad" to "الاتحاد",
        "al-ahli" to "الأهلي", "al-shabab" to "الشباب", "al-ettifaq" to "الاتفاق",
        "al-taawoun" to "التعاون", "al-fateh" to "الفتح", "al-fatah" to "الفتح",
        "al-qadsiah" to "القادسية", "al-qadisiyah" to "القادسية", "al-qadisiya" to "القادسية",
        "al-ahli saudi" to "الأهلي", "al-hilal saudi" to "الهلال",
        "al-nassr saudi" to "النصر", "al-wehda" to "الوحدة", "al-raed" to "الرائد",
        "al-tai" to "الطائي", "al-batin" to "الباطن", "al-adalah" to "العدالة",
        "al-ain" to "العين", "al-orobah" to "العروبة", "al-jabalain" to "الجبلين",
        "tottenham" to "توتنهام", "newcastle" to "نيوكاسل", "aston villa" to "أستون فيلا",
        "west ham" to "وست هام", "brighton" to "برايتون", "everton" to "إيفرتون",
        "leicester" to "ليستر", "wolverhampton" to "وولفرهامبتون", "nottingham" to "نوتنغهام",
        "borussia dortmund" to "دورتموند", "rb leipzig" to "لايبزيغ", "bayer leverkusen" to "ليفركوزن",
        "atletico madrid" to "أتلتيكو مدريد", "atlético madrid" to "أتلتيكو مدريد",
        "inter" to "إنتر", "ac milan" to "ميلان", "juventus" to "يوفنتوس", "napoli" to "نابولي",
        "roma" to "روما", "lazio" to "لاتسيو", "marseille" to "مارسيليا", "monaco" to "موناكو",
        "al-khaleej" to "الخليج", "al-fayha" to "الفيحاء", "damac" to "ضمك",
        "al-riyadh" to "الرياض", "al-kholood" to "الخلود", "al-hazem" to "الحزم",
        "neom" to "نيوم", "al-najma" to "النجمة", "al-okhdood" to "الأخدود",
        "real madrid" to "ريال مدريد", "barcelona" to "برشلونة",
        "manchester city" to "مانشستر سيتي", "manchester united" to "مانشستر يونايتد",
        "liverpool" to "ليفربول", "arsenal" to "أرسنال", "chelsea" to "تشيلسي",
        "bayern munich" to "بايرن ميونخ", "paris saint-germain" to "باريس سان جيرمان",
        "saudi arabia" to "السعودية",
        "malaga" to "ملقا", "málaga" to "ملقا", "sevilla" to "إشبيلية",
        "valencia" to "فالنسيا", "villarreal" to "فياريال", "real betis" to "ريال بيتيس",
        "betis" to "ريال بيتيس", "real sociedad" to "ريال سوسيداد",
        "athletic club" to "أتلتيك بلباو", "athletic bilbao" to "أتلتيك بلباو",
        "celta vigo" to "سيلتا فيغو", "celta" to "سيلتا فيغو", "getafe" to "خيتافي",
        "osasuna" to "أوساسونا", "mallorca" to "مايوركا", "girona" to "جيرونا",
        "rayo vallecano" to "رايو فايكانو", "alaves" to "ألافيس", "alavés" to "ألافيس",
        "las palmas" to "لاس بالماس", "leganes" to "ليغانيس", "leganés" to "ليغانيس",
        "valladolid" to "بلد الوليد", "espanyol" to "إسبانيول", "elche" to "إلتشي",
        "granada" to "غرناطة", "cadiz" to "قادش", "cádiz" to "قادش",
        "almeria" to "ألميريا", "almería" to "ألميريا", "levante" to "ليفانتي",
        "fiorentina" to "فيورنتينا", "atalanta" to "أتالانتا", "bologna" to "بولونيا",
        "torino" to "تورينو", "udinese" to "أودينيزي", "genoa" to "جنوى",
        "cagliari" to "كالياري", "empoli" to "إمبولي", "lecce" to "ليتشي",
        "verona" to "فيرونا", "parma" to "بارما", "como" to "كومو",
        "stuttgart" to "شتوتغارت", "eintracht frankfurt" to "آينتراخت فرانكفورت",
        "frankfurt" to "فرانكفورت", "wolfsburg" to "فولفسبورغ",
        "borussia monchengladbach" to "بوروسيا مونشنغلادباخ",
        "freiburg" to "فرايبورغ", "hoffenheim" to "هوفنهايم", "mainz" to "ماينز",
        "werder bremen" to "فيردر بريمن", "hamburg" to "هامبورغ", "schalke" to "شالكه",
        "lille" to "ليل", "lyon" to "ليون", "nice" to "نيس", "lens" to "لانس",
        "rennes" to "رين", "nantes" to "نانت", "toulouse" to "تولوز",
        "auxerre" to "أوكسير", "strasbourg" to "ستراسبورغ", "brest" to "بريست",
        "fulham" to "فولهام", "crystal palace" to "كريستال بالاس",
        "bournemouth" to "بورنموث", "brentford" to "برينتفورد",
        "sunderland" to "سندرلاند", "leeds" to "ليدز", "burnley" to "بيرنلي",
        "ajax" to "أياكس", "psv" to "آيندهوفن", "feyenoord" to "فينورد",
        "porto" to "بورتو", "benfica" to "بنفيكا", "sporting cp" to "سبورتينغ لشبونة",
        "celtic" to "سلتيك", "rangers" to "رينجرز", "galatasaray" to "غلطة سراي",
        "fenerbahce" to "فنربخشة", "fenerbahçe" to "فنربخشة",
    )

    fun arabicTeam(name: String): String {
        // API-Football writes «Al Kholood», the map «al-kholood»: normalise both
        // sides or every Saudi club silently misses its Arabic name (and its
        // channel match in the guide, which searches by these names).
        fun norm(s: String) = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .lowercase().trim().replace('-', ' ').replace('_', ' ')
            .replace(Regex("""\s+(fc|cf|sc|afc|club)$"""), "")
            .replace(Regex("""\s+"""), " ").trim()
        val key = norm(name)
        return teamAr.entries.firstOrNull {
            val k = norm(it.key)
            key == k || key.startsWith(k + " ")
        }?.value ?: ""
    }

    /** Short display name: Arabic when known, else the English name without FC/CF noise. */
    fun shortTeam(name: String): String =
        arabicTeam(name).ifBlank {
            name.trim().replace(Regex("""(?i)\s+(FC|CF|SC|AFC|Club)$"""), "").trim()
        }

    /**
     * One Arabic name per competition, everywhere it appears (cards, hero,
     * notifications, analyst tile): the catalogue label when known, else the
     * source name as-is. Screens must not invent their own variant.
     */
    fun leagueLabel(leagueId: Long, leagueName: String): String =
        catalogue.firstOrNull { it.id == leagueId }?.label
            ?: catalogue.firstOrNull { it.name.equals(leagueName.trim(), ignoreCase = true) }?.label
            ?: leagueName.trim()

    /**
     * Score in RTL reading order: the home team sits on the RIGHT of every
     * card, so the home number must sit on the right of the score too.
     * An LTR isolate ("⁦2 – 1⁩") puts the home digit on the LEFT, next to
     * the away team — Atlético 2-1 Valencia read as Valencia winning.
     * RLI (U+2067) keeps home first in RTL order: home digit rightmost.
     */
    fun scoreText(home: Int, away: Int): String = "\u2067$home \u2013 $away\u2069"

    /** Round label in Arabic; "Regular Season - 16" is «الجولة 16», never raw English. */
    fun arabicRound(round: String): String {
        val r = round.trim()
        if (r.isBlank()) return ""
        val num = Regex("""(\d+)\s*$""").find(r)?.groupValues?.get(1)
        val t = r.lowercase()
        return when {
            "regular season" in t -> if (num != null) "الجولة $num" else "الموسم الاعتيادي"
            t == "regular" -> "الموسم الاعتيادي"
            "group stage" in t -> if (num != null) "دور المجموعات · الجولة $num" else "دور المجموعات"
            "round of 16" in t -> "دور الـ16"
            "quarter" in t -> "ربع النهائي"
            "semi" in t -> "نصف النهائي"
            t == "final" || " final" in t -> "النهائي"
            "3rd place" in t || "third place" in t -> "مباراة المركز الثالث"
            "league stage" in t -> if (num != null) "مرحلة الدوري · الجولة $num" else "مرحلة الدوري"
            "knockout" in t || "play-off" in t || "playoff" in t -> "الأدوار الإقصائية"
            r.all { it.isDigit() } -> "الجولة $r"
            else -> r
        }
    }

    /** Arabic player names where a settled Arabic spelling exists; else the source name. */
    private val playerAr = mapOf(
        "umar sadiq" to "عمر صادق", "sadiq umar" to "عمر صادق",
        "guido rodríguez" to "غيدو رودريغيز", "guido rodriguez" to "غيدو رودريغيز",
        "alejandro grimaldo" to "أليكس غريمالدو", "alex grimaldo" to "أليكس غريمالدو",
        "josé manuel copete" to "خوسيه مانويل كوبيت", "jose manuel copete" to "خوسيه مانويل كوبيت",
        "copete" to "كوبيت",
        "julián alvarez" to "خوليان ألفاريز", "julian alvarez" to "خوليان ألفاريز",
        "antoine griezmann" to "أنطوان غريزمان", "alexander sørloth" to "ألكسندر سورلوث",
        "jan oblak" to "يان أوبلاك", "koke" to "كوكي", "marcos llorente" to "ماركوس يورينتي",
        "kylian mbappé" to "كيليان مبابي", "kylian mbappe" to "كيليان مبابي",
        "vinícius júnior" to "فينيسيوس جونيور", "vinicius junior" to "فينيسيوس جونيور",
        "jude bellingham" to "جود بيلينغهام", "lamine yamal" to "لامين يامال",
        "robert lewandowski" to "روبرت ليفاندوفسكي", "raphinha" to "رافينيا",
        "mohamed salah" to "محمد صلاح", "erling haaland" to "إيرلينغ هالاند",
        "kevin de bruyne" to "كيفين دي بروين", "bukayo saka" to "بوكايو ساكا",
        "bruno fernandes" to "برونو فيرنانديز", "harry kane" to "هاري كين",
        "cristiano ronaldo" to "كريستيانو رونالدو", "lionel messi" to "ليونيل ميسي",
        "neymar" to "نيمار", "karim benzema" to "كريم بنزيما",
        "salem al-dawsari" to "سالم الدوسري", "salem aldawsari" to "سالم الدوسري",
    )

    fun arabicPlayer(name: String): String =
        playerAr[name.trim().lowercase()] ?: name.trim()

    /** Known stadiums in Arabic; unknown ones shortened, never a long raw string. */
    fun arabicVenue(venue: String): String {
        val v = venue.trim()
        val t = v.lowercase()
        return when {
            "alinma" in t -> "ملعب الإنماء"
            "saud bin jalawi" in t -> "ملعب الأمير سعود بن جلوي"
            "king abdullah sports city" in t || "al-jawhara" in t || "al jawhara" in t -> "مدينة الملك عبدالله الرياضية"
            "king fahd" in t -> "ملعب الملك فهد الدولي"
            "king saud university" in t || "ksu" in t -> "ملعب جامعة الملك سعود"
            "prince faisal bin fahd" in t -> "ملعب الأمير فيصل بن فهد"
            "prince mohammed bin fahd" in t -> "ملعب الأمير محمد بن فهد"
            "prince abdullah al-faisal" in t || "abdullah al faisal" in t -> "ملعب الأمير عبدالله الفيصل"
            "king abdulaziz" in t -> "ملعب مدينة الملك عبدالعزيز الرياضية"
            "al-awwal park" in t || "al awwal park" in t -> "الأول بارك"
            "kingdom arena" in t -> "المملكة أرينا"
            "riyadh air metropolitano" in t || "metropolitano" in t || "wanda" in t -> "رياض إير ميتروبوليتانو"
            "santiago bernabeu" in t || "bernabeu" in t -> "سانتياغو برنابيو"
            "mestalla" in t -> "ميستايا"
            "benito villamarin" in t || "villamarín" in t -> "بينيتو فيامارين"
            "ramon sanchez" in t || "sánchez-pizjuán" in t || "sanchez-pizjuan" in t -> "رامون سانشيز بيثخوان"
            "san mames" in t || "san mamés" in t -> "سان ماميس"
            "reale arena" in t || "anoeta" in t -> "ريالي أرينا"
            "olympic lluis" in t || "montjuic" in t || "montjuïc" in t -> "الملعب الأولمبي لويس كومبانيس"
            "tottenham hotspur" in t -> "توتنهام هوتسبير"
            "etihad stadium" in t -> "الاتحاد (مانشستر)"
            "st james" in t -> "سانت جيمس بارك"
            "villa park" in t -> "فيلا بارك"
            "goodison" in t -> "غوديسون بارك"
            "westfalenstadion" in t || "signal iduna" in t -> "سيغنال إيدونا بارك"
            "olimpico" in t -> "الأولمبيكو"
            "diego armando maradona" in t -> "دييغو أرماندو مارادونا"
            "juventus stadium" in t || "allianz stadium" in t -> "ملعب يوفنتوس"
            "velodrome" in t || "vélodrome" in t -> "فيلودروم"
            "groupama" in t -> "غروباما"
            "lusail" in t -> "لوسيل"
            "camp nou" in t || "spotify camp" in t -> "كامب نو"
            "old trafford" in t -> "أولد ترافورد"
            "anfield" in t -> "أنفيلد"
            "emirates" in t -> "الإمارات"
            "stamford bridge" in t -> "ستامفورد بريدج"
            "etihad" in t -> "الاتحاد (مانشستر)"
            "allianz arena" in t -> "أليانز أرينا"
            "san siro" in t -> "سان سيرو"
            "parc des princes" in t -> "حديقة الأمراء"
            else -> v.replace(Regex("""(?i)\s+Stadium$"""), "").trim()
        }
    }

    /** Event line in Arabic: type translated, team names Arabic, player kept. */
    fun arabicEvent(e: String): String {
        var s = e
        val types = listOf(
            "Normal Goal" to "هدف", "Own Goal" to "هدف عكسي",
            "Penalty Goal" to "هدف من ركلة جزاء", "Missed Penalty" to "ركلة جزاء ضائعة",
            "Yellow Card" to "بطاقة صفراء", "Red Card" to "بطاقة حمراء",
            "Second Yellow" to "بطاقة صفراء ثانية",
            "Substitution" to "تبديل", "Goal" to "هدف",
            "Goal Disallowed" to "هدف ملغي", "Var" to "حكم الفيديو",
            "Goal cancelled" to "هدف ملغي", "Penalty confirmed" to "ركلة جزاء مؤكدة",
            "Penalty cancelled" to "ركلة جزاء ملغاة",
            "Card" to "بطاقة", "Penalty" to "ركلة جزاء",
        )
        for ((en, ar) in types) s = s.replace(en, ar, ignoreCase = true)
        for ((en, ar) in playerAr) {
            s = Regex("(?i)" + Regex.escape(en)).replace(s, ar)
        }
        for ((en, ar) in teamAr) {
            s = Regex("(?i)" + Regex.escape(en) + "(\\s+(FC|CF|SC))?").replace(s, ar)
        }
        return s
    }

    /** Statistic name in Arabic. */
    fun arabicStat(name: String): String = when (name.trim().lowercase()) {
        "ball possession" -> "الاستحواذ"
        "total shots" -> "التسديدات"
        "shots on goal", "shots on target" -> "تسديدات على المرمى"
        "shots off goal", "shots off target" -> "تسديدات خارج المرمى"
        "blocked shots" -> "تسديدات محجوبة"
        "corner kicks" -> "الركنيات"
        "offsides" -> "التسلل"
        "fouls" -> "الأخطاء"
        "yellow cards" -> "بطاقات صفراء"
        "red cards" -> "بطاقات حمراء"
        "goalkeeper saves" -> "تصديات الحارس"
        "total passes" -> "التمريرات"
        "passes accurate" -> "تمريرات صحيحة"
        "passes %" -> "دقة التمرير"
        "expected goals", "xg" -> "الأهداف المتوقعة"
        "shots insidebox" -> "تسديدات داخل المنطقة"
        "shots outsidebox" -> "تسديدات خارج المنطقة"
        else -> name
    }

    private fun epoch(y: Int, m: Int, d: Int): Long =
        Calendar.getInstance().apply {
            set(y, m - 1, d, 0, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

    private lateinit var app: Context
    fun init(ctx: Context) { app = ctx.applicationContext }
    private val sp get() = app.getSharedPreferences("5broz.football", Context.MODE_PRIVATE)

    // ---- what this profile follows (ordered; order is the family's own ranking) ----

    private fun profileKey(): String = runCatching { Prefs.profileId }.getOrNull()
        ?.takeIf { it.isNotBlank() } ?: "device"

    private fun readList(key: String): JSONArray =
        runCatching { JSONArray(sp.getString("$key.${profileKey()}", "[]")) }.getOrDefault(JSONArray())

    private fun writeList(key: String, arr: JSONArray) {
        sp.edit().putString("$key.${profileKey()}", arr.toString()).apply()
    }

    fun followedLeagues(): List<League> {
        val arr = readList("leagues")
        if (arr.length() == 0) return catalogue.take(3) // a sensible first shelf, changeable
        return (0 until arr.length()).mapNotNull { i ->
            arr.optJSONObject(i)?.let { j ->
                League(
                    j.optLong("id"), j.optString("name"), j.optString("ar"),
                    j.str("badge"), j.optString("country"), j.optLong("starts"),
                )
            }
        }
    }

    fun setFollowedLeagues(list: List<League>) {
        val arr = JSONArray()
        list.forEach { l ->
            arr.put(
                JSONObject().put("id", l.id).put("name", l.name).put("ar", l.nameAr)
                    .put("badge", l.badge ?: "").put("country", l.country).put("starts", l.startsAt),
            )
        }
        writeList("leagues", arr)
    }

    fun toggleLeague(l: League): List<League> {
        val cur = followedLeagues()
        val next = if (cur.any { it.id == l.id }) cur.filter { it.id != l.id } else cur + l
        setFollowedLeagues(next)
        return next
    }

    fun moveLeague(id: Long, step: Int): List<League> {
        val cur = followedLeagues().toMutableList()
        val i = cur.indexOfFirst { it.id == id }
        val j = i + step
        if (i < 0 || j !in cur.indices) return cur
        val tmp = cur[i]; cur[i] = cur[j]; cur[j] = tmp
        setFollowedLeagues(cur)
        return cur
    }

    fun followedTeams(): List<Team> {
        val arr = readList("teams")
        return (0 until arr.length()).mapNotNull { i ->
            arr.optJSONObject(i)?.let { j ->
                Team(j.optLong("id"), j.optString("name"), j.optString("ar"), j.str("badge"), j.optLong("league"))
            }
        }
    }

    fun setFollowedTeams(list: List<Team>) {
        val arr = JSONArray()
        list.forEach { t ->
            arr.put(
                JSONObject().put("id", t.id).put("name", t.name).put("ar", t.nameAr)
                    .put("badge", t.badge ?: "").put("league", t.leagueId),
            )
        }
        writeList("teams", arr)
    }

    fun toggleTeam(t: Team): List<Team> {
        val cur = followedTeams()
        val next = if (cur.any { it.id == t.id }) cur.filter { it.id != t.id } else cur + t
        setFollowedTeams(next)
        return next
    }

    fun moveTeam(id: Long, step: Int): List<Team> {
        val cur = followedTeams().toMutableList()
        val i = cur.indexOfFirst { it.id == id }
        val j = i + step
        if (i < 0 || j !in cur.indices) return cur
        val tmp = cur[i]; cur[i] = cur[j]; cur[j] = tmp
        setFollowedTeams(cur)
        return cur
    }

    // ---- fetching, cached on the device and shown instantly ----

    private fun cacheFile() = File(app.filesDir, "football-matches.json")

    /** Matches kept from last time, for an instant first paint. */
    @Volatile private var matchesMem: List<Match>? = null

    /** Memory only — never touches disk, safe to call while composing a tab. */
    fun peekMatches(): List<Match> = matchesMem ?: emptyList()

    /** Parse the kept matches file once, off the main thread (tab entry used to parse it in composition). */
    suspend fun warmMatches() = withContext(Dispatchers.IO) {
        runCatching { cachedMatches() }
        Unit
    }

    fun cachedMatches(): List<Match> {
        matchesMem?.let { return it }
        val f = cacheFile()
        if (!f.exists()) return emptyList()
        return runCatching {
            val arr = JSONObject(f.readText()).optJSONArray("matches") ?: JSONArray()
            (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let(::matchFromJson) }
        }.getOrDefault(emptyList()).also { if (it.isNotEmpty()) matchesMem = it }
    }

    private fun saveMatches(list: List<Match>) {
        runCatching {
            val arr = JSONArray()
            list.forEach { m ->
                arr.put(
                    JSONObject().put("id", m.id).put("leagueId", m.leagueId)
                        .put("league", m.leagueName).put("home", m.home).put("away", m.away)
                        .put("hb", m.homeBadge ?: "").put("ab", m.awayBadge ?: "")
                        .put("start", m.start)
                        .put("hs", m.homeScore ?: -1).put("as", m.awayScore ?: -1)
                        .put("status", m.status).put("venue", m.venue).put("round", m.round)
                        .put("apiId", m.apiId).put("minute", m.minute),
                )
            }
            cacheFile().writeText(JSONObject().put("at", System.currentTimeMillis()).put("matches", arr).toString())
            matchesMem = list
        }
    }

    private fun matchFromJson(j: JSONObject): Match? {
        val id = j.optLong("id", -1)
        if (id < 0) return null
        return Match(
            id, j.optLong("leagueId"), j.optString("league"),
            j.optString("home"), j.optString("away"), j.str("hb"), j.str("ab"),
            j.optLong("start"),
            j.optInt("hs", -1).takeIf { it >= 0 }, j.optInt("as", -1).takeIf { it >= 0 },
            j.optString("status"), j.optString("venue"), j.optString("round"),
            j.optLong("apiId"), j.optInt("minute", -1),
        )
    }

    private fun parseEvent(j: JSONObject): Match? {
        val id = j.optLong("idEvent", -1)
        if (id < 0) return null
        val ts = j.optString("strTimestamp")
        var start = 0L
        if (ts.isNotBlank()) {
            start = runCatching {
                SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US)
                    .apply { timeZone = TimeZone.getTimeZone("UTC") }
                    .parse(ts.take(19))?.time ?: 0L
            }.getOrDefault(0L)
        }
        if (start <= 0) {
            val d = j.optString("dateEvent")
            val t = j.optString("strTime").ifBlank { "00:00:00" }
            start = runCatching {
                SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
                    .apply { timeZone = TimeZone.getTimeZone("UTC") }
                    .parse("$d $t")?.time ?: 0L
            }.getOrDefault(0L)
        }
        if (start <= 0) return null
        return Match(
            id = id,
            leagueId = j.optLong("idLeague"),
            leagueName = j.optString("strLeague"),
            home = j.optString("strHomeTeam"),
            away = j.optString("strAwayTeam"),
            homeBadge = j.str("strHomeTeamBadge"),
            awayBadge = j.str("strAwayTeamBadge"),
            start = start,
            homeScore = if (j.isNull("intHomeScore")) null else j.optInt("intHomeScore", -1).takeIf { it >= 0 },
            awayScore = if (j.isNull("intAwayScore")) null else j.optInt("intAwayScore", -1).takeIf { it >= 0 },
            status = j.optString("strStatus"),
            venue = j.optString("strVenue"),
            round = j.optString("intRound"),
        )
    }

    private suspend fun events(path: String): List<Match> = runCatching {
        val o = JSONObject(Net.get("$BASE/$path", timeoutSec = 8))
        val arr = o.optJSONArray("events") ?: o.optJSONArray("results") ?: JSONArray()
        (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let(::parseEvent) }
    }.getOrDefault(emptyList())


    // ---- house server first (API-Football via /api/football), TheSportsDB fallback ----

    /** True once the house server answered with real data this session. */
    @Volatile var serverLive: Boolean = false
        private set

    private suspend fun server(path: String): JSONObject? {
        val t0 = System.currentTimeMillis()
        val out = runCatching {
            val token = runCatching { Prefs.houseToken }.getOrDefault("")
            if (token.isBlank()) return@runCatching null
            val o = JSONObject(
                Net.get(
                    "${Net.SITE}/api/health?football=1&$path",
                    headers = mapOf("x-house" to token),
                    timeoutSec = 10,
                ),
            )
            if (o.optBoolean("ok")) o.also { serverLive = true } else null
        }.getOrNull()
        // Visible in Settings -> «حالة المصادر»: a dead source is named, not silent.
        runCatching {
            SourceHealth.record(
                app, "football", out != null,
                if (out != null) "يرد بالبيانات الحية" else ArabicErrors.describe("football"),
                System.currentTimeMillis() - t0,
            )
        }
        return out
    }

    private fun serverMatch(j: JSONObject): Match? {
        val start = j.optLong("start")
        if (start <= 0) return null
        val apiId = j.optLong("apiId")
        return Match(
            // negative id space for server matches, so they never collide with
            // TheSportsDB ids in caches and lists
            id = if (apiId > 0) -apiId else j.optLong("id"),
            leagueId = j.optLong("leagueId"),
            leagueName = j.optString("league"),
            home = j.optString("home"),
            away = j.optString("away"),
            homeBadge = j.str("homeBadge"),
            awayBadge = j.str("awayBadge"),
            start = start,
            homeScore = j.optInt("homeScore", -1).takeIf { it >= 0 },
            awayScore = j.optInt("awayScore", -1).takeIf { it >= 0 },
            status = j.optString("status"),
            venue = j.optString("venue"),
            round = j.optString("round"),
            apiId = apiId,
            minute = j.optInt("minute", -1),
            leagueBadge = j.str("leagueBadge"),
            country = j.optString("country"),
        )
    }

    private fun serverMatches(o: JSONObject?): List<Match> {
        val arr = o?.optJSONArray("matches") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let(::serverMatch) }
    }

    /**
     * Live scores for followed clubs, for goal alerts while the section is open.
     * One server call, cached two minutes upstream — polling faster than that
     * would only burn the family's daily quota.
     */
    suspend fun liveScores(leagues: List<League>): List<Match> = withContext(Dispatchers.IO) {
        val ids = leagues.take(16).joinToString(",") { it.id.toString() }
        serverMatches(server("type=live&leagues=$ids")).filter { it.isLive() }
    }

    private val dayCache = java.util.concurrent.ConcurrentHashMap<String, List<Match>>()

    /** Every catalogue league on one day — one cached server call per day. */
    suspend fun dayMatches(date: String): List<Match> = withContext(Dispatchers.IO) {
        dayCache[date]?.let { return@withContext it }
        val got = serverMatches(server("type=day&date=$date"))
        if (got.isNotEmpty()) dayCache[date] = got
        got
    }

    /**
     * Fixtures for everything followed: next + recent per league, next + last per club.
     * Progress is reported as each source lands, so the schedule fills instead of waiting.
     */
    suspend fun matches(
        leagues: List<League>,
        teams: List<Team>,
        onProgress: (List<Match>) -> Unit,
    ): List<Match> = withContext(Dispatchers.IO) {
        val byId = LinkedHashMap<Long, Match>()
        cachedMatches().forEach { byId[it.id] = it }
        if (byId.isNotEmpty()) withContext(Dispatchers.Main) { onProgress(sorted(byId.values)) }

        // House server first: today's live scores + each followed league's
        // fixtures in two cached calls. Only if it has no key/quota do we
        // spend the slower per-league TheSportsDB fan-out below.
        val leagueIds = leagues.take(12).joinToString(",") { it.id.toString() }
        if (leagueIds.isNotBlank()) {
            val fromServer = serverMatches(server("type=fixtures&leagues=$leagueIds")) +
                serverMatches(server("type=today&leagues=$leagueIds"))
            if (fromServer.isNotEmpty()) {
                fromServer.forEach { byId[it.id] = it }
                val now = System.currentTimeMillis()
                val kept = sorted(byId.values).filter {
                    it.start > now - 7 * 86_400_000L && it.start < now + 62 * 86_400_000L
                }
                saveMatches(kept)
                withContext(Dispatchers.Main) { onProgress(kept) }
                return@withContext kept
            }
        }

        val jobs = ArrayList<suspend () -> List<Match>>()
        leagues.take(12).forEach { l ->
            jobs += { events("eventsnextleague.php?id=${l.id}") }
            jobs += { events("eventspastleague.php?id=${l.id}") }
        }
        teams.take(12).forEach { t ->
            jobs += { events("eventsnext.php?id=${t.id}") }
            jobs += { events("eventslast.php?id=${t.id}") }
        }
        val sem = Semaphore(6)
        coroutineScope {
            jobs.map { job ->
                async {
                    sem.withPermit {
                        val got = job()
                        synchronized(byId) { got.forEach { byId[it.id] = it } }
                        val snapshot = sorted(byId.values)
                        withContext(Dispatchers.Main) { onProgress(snapshot) }
                    }
                }
            }.awaitAll()
        }
        // keep a sane window: last week to the next two months
        val now = System.currentTimeMillis()
        val kept = sorted(byId.values).filter { it.start > now - 7 * 86_400_000L && it.start < now + 62 * 86_400_000L }
        saveMatches(kept)
        withContext(Dispatchers.Main) { onProgress(kept) }
        kept
    }

    private fun sorted(list: Collection<Match>): List<Match> {
        val now = System.currentTimeMillis()
        return list.sortedWith(
            compareByDescending<Match> { it.isLive(now) }
                .thenBy { if (it.start >= now - 130 * 60_000L) it.start else Long.MAX_VALUE - it.start },
        )
    }

    /** Search clubs by name (English names in the source; Arabic aliases for Saudi clubs). */
    suspend fun searchTeams(query: String): List<Team> = withContext(Dispatchers.IO) {
        val q = query.trim()
        if (q.length < 2) return@withContext emptyList()
        val english = teamAr.entries.firstOrNull { it.value == q }?.key ?: q
        runCatching {
            val o = JSONObject(
                Net.get("$BASE/searchteams.php?t=${URLEncoder.encode(english, "UTF-8")}", timeoutSec = 8),
            )
            val arr = o.optJSONArray("teams") ?: JSONArray()
            (0 until arr.length()).mapNotNull { i ->
                val j = arr.optJSONObject(i) ?: return@mapNotNull null
                if (!j.optString("strSport").equals("Soccer", true)) return@mapNotNull null
                val name = j.optString("strTeam")
                Team(j.optLong("idTeam"), name, arabicTeam(name), j.str("strBadge"), j.optLong("idLeague"))
            }.take(20)
        }.getOrDefault(emptyList())
    }

    /** Search leagues beyond the curated shelf, from the full soccer list (cached a day). */
    suspend fun searchLeagues(query: String): List<League> = withContext(Dispatchers.IO) {
        val q = query.trim().lowercase()
        if (q.length < 2) return@withContext emptyList()
        val fromCatalogue = catalogue.filter {
            q in it.name.lowercase() || q in it.nameAr || q in it.country.lowercase()
        }
        val file = File(app.filesDir, "football-leagues.json")
        val fresh = file.exists() && System.currentTimeMillis() - file.lastModified() < 86_400_000L
        val raw = if (fresh) {
            runCatching { file.readText() }.getOrDefault("")
        } else {
            runCatching { Net.get("$BASE/all_leagues.php", timeoutSec = 10) }
                .onSuccess { runCatching { file.writeText(it) } }
                .getOrDefault("")
        }
        if (raw.isBlank()) return@withContext fromCatalogue
        val found = runCatching {
            val arr = JSONObject(raw).optJSONArray("leagues") ?: JSONArray()
            (0 until arr.length()).mapNotNull { i ->
                val j = arr.optJSONObject(i) ?: return@mapNotNull null
                if (!j.optString("strSport").equals("Soccer", true)) return@mapNotNull null
                val name = j.optString("strLeague")
                if (q !in name.lowercase() && q !in j.optString("strCountry").lowercase()) {
                    return@mapNotNull null
                }
                League(j.optLong("idLeague"), name, "", j.str("strBadge"), j.optString("strCountry"))
            }.take(30)
        }.getOrDefault(emptyList())
        (fromCatalogue + found).distinctBy { it.id }
    }

    private fun season(): String {
        val c = Calendar.getInstance()
        val y = c.get(Calendar.YEAR)
        return if (c.get(Calendar.MONTH) >= Calendar.JULY) "$y-${y + 1}" else "${y - 1}-$y"
    }

    /** League table: full from the house server, truncated free fallback labelled in UI. */
    suspend fun table(league: League): List<TableRow> = withContext(Dispatchers.IO) {
        server("type=standings&league=${league.id}")?.optJSONArray("table")?.let { arr ->
            val rows = (0 until arr.length()).mapNotNull { i ->
                val j = arr.optJSONObject(i) ?: return@mapNotNull null
                TableRow(
                    rank = j.optInt("rank", i + 1), team = j.optString("team"),
                    badge = j.str("badge"), played = j.optInt("played"),
                    won = j.optInt("won"), drawn = j.optInt("drawn"), lost = j.optInt("lost"),
                    goalDiff = j.optInt("goalDiff"), points = j.optInt("points"),
                    form = j.optString("form"),
                    goalsFor = j.optInt("goalsFor", -1), goalsAgainst = j.optInt("goalsAgainst", -1),
                )
            }.sortedBy { it.rank }
            if (rows.isNotEmpty()) return@withContext rows
        }
        runCatching {
            val o = JSONObject(
                Net.get("$BASE/lookuptable.php?l=${league.id}&s=${season()}", timeoutSec = 8),
            )
            val arr = o.optJSONArray("table") ?: JSONArray()
            (0 until arr.length()).mapNotNull { i ->
                val j = arr.optJSONObject(i) ?: return@mapNotNull null
                TableRow(
                    rank = j.optInt("intRank", i + 1),
                    team = j.optString("strTeam"),
                    badge = j.str("strBadge"),
                    played = j.optInt("intPlayed"),
                    won = j.optInt("intWin"),
                    drawn = j.optInt("intDraw"),
                    lost = j.optInt("intLoss"),
                    goalDiff = j.optInt("intGoalDifference"),
                    points = j.optInt("intPoints"),
                    form = j.optString("strForm"),
                    goalsFor = j.optInt("intGoalsFor", -1), goalsAgainst = j.optInt("intGoalsAgainst", -1),
                )
            }.sortedBy { it.rank }
        }.getOrDefault(emptyList())
    }

    /**
     * Top scorers derived from goal details in recent league events. The free source has
     * no scorers endpoint, so this is partial by construction and labelled as such.
     */
    suspend fun scorers(league: League): List<Scorer> = withContext(Dispatchers.IO) {
        server("type=scorers&league=${league.id}")?.optJSONArray("scorers")?.let { arr ->
            val rows = (0 until arr.length()).mapNotNull { i ->
                val j = arr.optJSONObject(i) ?: return@mapNotNull null
                Scorer(j.optString("player"), j.optString("team"), j.optInt("goals"))
                    .takeIf { it.player.isNotBlank() }
            }
            if (rows.isNotEmpty()) return@withContext rows
        }
        runCatching {
            val o = JSONObject(Net.get("$BASE/eventspastleague.php?id=${league.id}", timeoutSec = 8))
            val arr = o.optJSONArray("events") ?: JSONArray()
            val goals = HashMap<Pair<String, String>, Int>()
            for (i in 0 until arr.length()) {
                val j = arr.optJSONObject(i) ?: continue
                listOf(
                    j.optString("strHomeGoalDetails") to j.optString("strHomeTeam"),
                    j.optString("strAwayGoalDetails") to j.optString("strAwayTeam"),
                ).forEach { (details, team) ->
                    details.split(";").map { it.trim() }.filter { it.isNotBlank() }.forEach { entry ->
                        val player = entry.substringBefore("'").substringBefore("(").trim()
                            .replace(Regex("""^\d+[:\s]*"""), "").trim()
                        if (player.length in 2..40) {
                            val key = player to team
                            goals[key] = (goals[key] ?: 0) + 1
                        }
                    }
                }
            }
            goals.entries.map { Scorer(it.key.first, it.key.second, it.value) }
                .sortedByDescending { it.goals }.take(15)
        }.getOrDefault(emptyList())
    }

    /** Detail kept briefly in memory: the analyst tile and match page share one fetch. */
    private val detailCache = java.util.concurrent.ConcurrentHashMap<Long, Pair<Long, MatchDetail>>()

    /** Lineup, statistics and events for one match — partial on the free tier. */
    suspend fun detail(match: Match): MatchDetail = withContext(Dispatchers.IO) {
        val cacheKey = if (match.apiId > 0) match.apiId else match.id
        detailCache[cacheKey]?.let { (at, d) ->
            if (System.currentTimeMillis() - at < 60_000L) return@withContext d
        }
        val fresh = detailUncached(match)
        if (fresh.stats.isNotEmpty() || fresh.events.isNotEmpty() || fresh.teams.isNotEmpty()) {
            detailCache[cacheKey] = System.currentTimeMillis() to fresh
        }
        fresh
    }

    private suspend fun detailUncached(match: Match): MatchDetail = withContext(Dispatchers.IO) {
        if (match.apiId > 0) {
            server("type=detail&fixture=${match.apiId}")?.optJSONObject("detail")?.let { d ->
                fun strings(key: String): List<String> {
                    val a = d.optJSONArray(key) ?: return emptyList()
                    return (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() }
                }
                val statsArr = d.optJSONArray("stats") ?: JSONArray()
                val stats = (0 until statsArr.length()).mapNotNull { i ->
                    val pair = statsArr.optJSONArray(i) ?: return@mapNotNull null
                    pair.optString(0).takeIf { it.isNotBlank() }?.let { it to pair.optString(1) }
                }
                fun players(a: org.json.JSONArray?): List<PlayerLine> {
                    if (a == null) return emptyList()
                    return (0 until a.length()).mapNotNull { i ->
                        val p = a.optJSONObject(i) ?: return@mapNotNull null
                        val n = p.optString("name")
                        if (n.isBlank()) null else PlayerLine(
                            n, p.optInt("number"), p.optString("pos"), p.optString("grid"),
                        )
                    }
                }
                val teamsArr = d.optJSONArray("teams")
                val teams = if (teamsArr == null) emptyList() else (0 until teamsArr.length()).mapNotNull { i ->
                    val t = teamsArr.optJSONObject(i) ?: return@mapNotNull null
                    val start = players(t.optJSONArray("start"))
                    if (start.isEmpty()) null else TeamLineup(
                        t.optString("team"), t.optString("formation"), t.optString("color"),
                        t.optString("coach"), start, players(t.optJSONArray("subs")),
                    )
                }
                return@withContext MatchDetail(strings("lineup"), stats.map { arabicStat(it.first) to it.second }, strings("events").map { arabicEvent(it) }, partial = false, teams = teams)
            }
        }
        suspend fun rows(path: String, key: String): JSONArray = runCatching {
            JSONObject(Net.get("$BASE/$path", timeoutSec = 8)).optJSONArray(key) ?: JSONArray()
        }.getOrDefault(JSONArray())

        val lineupArr = rows("lookuplineup.php?id=${match.id}", "lineup")
        val rawPlayers = (0 until lineupArr.length()).mapNotNull { i ->
            val j = lineupArr.optJSONObject(i) ?: return@mapNotNull null
            val name = j.optString("strPlayer")
            if (name.isBlank()) null else Triple(
                j.optString("strTeam"),
                PlayerLine(name, j.optString("intSquadNumber").toIntOrNull() ?: 0, j.optString("strPosition")),
                j.optString("strSubstitute").equals("yes", true),
            )
        }
        val lineup = rawPlayers.map { (team, p, _) ->
            listOf(p.name, arabicPos(p.pos), shortTeam(team)).filter { it.isNotBlank() }.joinToString(" · ")
        }
        val teams = rawPlayers.groupBy { it.first }.entries.map { (team, ps) ->
            TeamLineup(
                team = team,
                start = ps.filter { !it.third }.map { it.second },
                subs = ps.filter { it.third }.map { it.second },
            )
        }.filter { it.start.isNotEmpty() }
        val statsArr = rows("lookupeventstats.php?id=${match.id}", "eventstats")
        val stats = (0 until statsArr.length()).mapNotNull { i ->
            val j = statsArr.optJSONObject(i) ?: return@mapNotNull null
            val name = j.optString("strStat")
            if (name.isBlank()) null else {
                name to "${j.optString("intHome")} – ${j.optString("intAway")}"
            }
        }
        val timelineArr = rows("lookuptimeline.php?id=${match.id}", "timeline")
        val events = (0 until timelineArr.length()).mapNotNull { i ->
            val j = timelineArr.optJSONObject(i) ?: return@mapNotNull null
            val what = listOf(j.optString("strTimeline"), j.optString("strPlayer"), j.optString("strTeam"))
                .filter { it.isNotBlank() }.joinToString(" · ")
            val minute = j.optString("intTime")
            if (what.isBlank()) null else if (minute.isNotBlank()) "⁦$minute'⁩ $what" else what
        }
        MatchDetail(lineup, stats.map { arabicStat(it.first) to it.second }, events.map { arabicEvent(it) }, partial = true, teams = teams)
    }
}
