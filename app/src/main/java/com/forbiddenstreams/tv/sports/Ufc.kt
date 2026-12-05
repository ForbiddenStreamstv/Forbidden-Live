package com.forbiddenstreams.tv.sports

import com.forbiddenstreams.tv.data.Http
import com.forbiddenstreams.tv.data.jsonObject
import com.forbiddenstreams.tv.data.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/** Dec 5: UFC on the Sports tab — events, their fight cards, fighter pictures and the fight odds (ESPN). */
data class Fighter(
    val id: String,
    val name: String,
    val short: String,
    val record: String?,
    val flag: String?,
    val country: String?,
    val winner: Boolean,
) {
    val headshot get() = "https://a.espncdn.com/i/headshots/mma/players/full/$id.png"
    val lastName get() = name.trim().substringAfterLast(' ')
}

data class FightOdds(val provider: String, val redML: String?, val blueML: String?, val redFav: Boolean?)

data class Fight(
    val id: String,
    val start: Long,
    val weight: String,
    /** "Main Card" / "Prelims" / "Early Prelims" (from ESPN's fight center), or "". */
    val segment: String,
    /** e.g. "Middleweight - Main Event". */
    val note: String?,
    val order: Int,
    val state: String,
    val detail: String,
    /** ESPN's order 1 (listed first, "home" in the odds). */
    val red: Fighter,
    /** ESPN's order 2 ("away" in the odds). */
    val blue: Fighter,
    val result: String?,
    val rounds: Int?,
) {
    val isLive get() = state == "in"
    val isFinal get() = state == "post"
}

data class UfcEvent(
    val id: String,
    val name: String,
    val start: Long,
    val venue: String?,
    val networks: List<String>,
    val fights: List<Fight>,
) {
    val isLive get() = fights.any { it.isLive } || (fights.any { it.isFinal } && fights.any { !it.isFinal })
    val isFinal get() = fights.isNotEmpty() && fights.all { it.isFinal }
    /** The main event: the last fight of the night. */
    val main get() = fights.maxByOrNull { it.start * 100 + it.order }
}

object Ufc {
    private const val SB = "https://site.api.espn.com/apis/site/v2/sports/mma/ufc/scoreboard"
    @Volatile var cached: List<UfcEvent>? = null
    private val odds = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, FightOdds?>>()
    private val cards = java.util.concurrent.ConcurrentHashMap<String, Map<String, Triple<String, String?, Int>>>()

    private fun parseTime(s: String?): Long? {
        if (s == null) return null
        for (f in listOf("yyyy-MM-dd'T'HH:mm'Z'", "yyyy-MM-dd'T'HH:mm:ss'Z'", "yyyy-MM-dd'T'HH:mm:ss.SSSXXX")) {
            try { return SimpleDateFormat(f, Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.parse(s)?.time } catch (e: Exception) { }
        }
        return null
    }

    private fun day(offset: Int): String =
        SimpleDateFormat("yyyyMMdd", Locale.US).format(Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, offset) }.time)

    /** Events from a week ago to 6 weeks ahead, soonest first. */
    suspend fun events(): List<UfcEvent> = withContext(Dispatchers.IO) {
        val j = jsonObject(Http.getFast("$SB?dates=${day(-7)}-${day(42)}&limit=50")) ?: return@withContext cached.orEmpty()
        val evs = j.optJSONArray("events") ?: return@withContext cached.orEmpty()
        val out = (0 until evs.length()).mapNotNull { i -> try { parseEvent(evs.getJSONObject(i)) } catch (e: Exception) { null } }
            .sortedBy { it.start }
        // Fight-center details (card segment and billing) for the events near now.
        val now = System.currentTimeMillis()
        val withCards = coroutineScope {
            out.map { e ->
                async {
                    if (e.start > now + 14 * 86_400_000L || e.start < now - 3 * 86_400_000L) e
                    else try { enrich(e) } catch (x: Exception) { e }
                }
            }.awaitAll()
        }
        cached = withCards
        withCards
    }

    private fun fighter(c: JSONObject): Fighter {
        val a = c.optJSONObject("athlete") ?: JSONObject()
        val rec = c.optJSONArray("records")?.let { r -> (0 until r.length()).mapNotNull { r.optJSONObject(it) }.firstOrNull()?.str("summary") }
        return Fighter(
            id = c.str("id") ?: a.str("id") ?: "",
            name = a.str("displayName") ?: a.str("fullName") ?: "TBA",
            short = a.str("shortName") ?: a.str("displayName") ?: "TBA",
            record = rec,
            flag = a.optJSONObject("flag")?.str("href"),
            country = a.optJSONObject("flag")?.str("alt"),
            winner = c.optBoolean("winner", false),
        )
    }

    private fun parseEvent(e: JSONObject): UfcEvent? {
        val comps = e.optJSONArray("competitions") ?: return null
        val nets = LinkedHashSet<String>()
        var venue: String? = null
        val fights = (0 until comps.length()).mapNotNull { i ->
            val c = comps.optJSONObject(i) ?: return@mapNotNull null
            val cs = c.optJSONArray("competitors") ?: return@mapNotNull null
            val list = (0 until cs.length()).mapNotNull { cs.optJSONObject(it) }
            if (list.size < 2) return@mapNotNull null
            val red = list.firstOrNull { it.optInt("order") == 1 } ?: list[0]
            val blue = list.firstOrNull { it !== red } ?: list[1]
            c.optJSONArray("broadcasts")?.let { b ->
                for (k in 0 until b.length()) b.optJSONObject(k)?.optJSONArray("names")?.let { n -> for (m in 0 until n.length()) n.optString(m).takeIf { it.isNotBlank() }?.let { nets += it } }
            }
            if (venue == null) venue = c.optJSONObject("venue")?.let { v ->
                val a = v.optJSONObject("address")
                listOfNotNull(v.str("fullName"), a?.str("city"), a?.str("country")?.takeIf { it != "USA" } ?: a?.str("state")).joinToString(" · ")
            }
            val st = c.optJSONObject("status")
            val type = st?.optJSONObject("type")
            val result = if (type?.str("state") == "post") {
                listOfNotNull(
                    c.optJSONArray("details")?.let { d -> (0 until d.length()).mapNotNull { d.optJSONObject(it)?.optJSONObject("type")?.str("text") }
                        .firstOrNull { it.contains("Winner", true) }?.removePrefix("Unofficial Winner ") },
                    st.optInt("period").takeIf { it > 0 }?.let { "R$it ${st.str("displayClock") ?: ""}".trim() },
                ).joinToString(" · ").ifBlank { null }
            } else null
            Fight(
                id = c.str("id") ?: return@mapNotNull null,
                start = parseTime(c.str("date")) ?: parseTime(e.str("date")) ?: 0L,
                weight = c.optJSONObject("type")?.str("abbreviation") ?: "",
                segment = "", note = null, order = i,
                state = type?.str("state") ?: "pre",
                detail = type?.str("shortDetail") ?: "",
                red = fighter(red), blue = fighter(blue),
                result = result,
                rounds = c.optJSONObject("format")?.optJSONObject("regulation")?.optInt("periods")?.takeIf { it > 0 },
            )
        }
        if (fights.isEmpty()) return null
        return UfcEvent(
            id = e.str("id") ?: return null,
            name = e.str("name") ?: "UFC",
            start = fights.minOf { it.start }.takeIf { it > 0 } ?: parseTime(e.str("date")) ?: 0L,
            venue = venue, networks = nets.toList(), fights = fights,
        )
    }

    /** Adds the card segment ("Main Card" / "Prelims") and billing ("Main Event") from ESPN's fight center. */
    private suspend fun enrich(e: UfcEvent): UfcEvent {
        val map = cards[e.id] ?: run {
            val j = jsonObject(Http.getFast("https://site.web.api.espn.com/apis/common/v3/sports/mma/ufc/fightcenter/${e.id}")) ?: return e
            val out = HashMap<String, Triple<String, String?, Int>>()
            val cs = j.optJSONObject("cards") ?: return e
            val keys = cs.keys()
            while (keys.hasNext()) {
                val card = cs.optJSONObject(keys.next()) ?: continue
                val seg = card.str("displayName") ?: ""
                val comps = card.optJSONArray("competitions") ?: continue
                for (i in 0 until comps.length()) {
                    val c = comps.optJSONObject(i) ?: continue
                    val id = c.str("id") ?: continue
                    out[id] = Triple(seg, c.str("note"), c.optInt("matchNumber", 99))
                }
            }
            cards[e.id] = out
            out
        }
        if (map.isEmpty()) return e
        return e.copy(fights = e.fights.map { f -> map[f.id]?.let { (seg, note, n) -> f.copy(segment = seg, note = note, order = n) } ?: f })
    }

    /** The card in viewing order: Main Card (main event first), then Prelims, then Early Prelims. */
    fun card(e: UfcEvent): List<Pair<String, List<Fight>>> {
        if (e.fights.none { it.segment.isNotBlank() }) return listOf("Fight card" to e.fights.sortedByDescending { it.start * 100 + it.order })
        val rank = { s: String -> when { s.contains("main", true) -> 0; s.contains("early", true) -> 2; s.isBlank() -> 3; else -> 1 } }
        return e.fights.groupBy { it.segment }.toList().sortedBy { rank(it.first) }
            .map { (seg, fs) -> seg.ifBlank { "More fights" } to fs.sortedBy { it.order } }
    }

    /** One fight's moneylines (DraftKings etc.), cached 5 minutes. */
    private val gate = Semaphore(4)
    suspend fun odds(e: UfcEvent, f: Fight): FightOdds? {
        odds[f.id]?.let { (t, v) -> if (System.currentTimeMillis() - t < 300_000) return v }
        val v = gate.withPermit {
            withContext(Dispatchers.IO) {
                try {
                    val j = jsonObject(Http.getFast("https://sports.core.api.espn.com/v2/sports/mma/leagues/ufc/events/${e.id}/competitions/${f.id}/odds"))
                    val it = j?.optJSONArray("items")?.optJSONObject(0) ?: return@withContext null
                    fun ml(side: String): Double? {
                        val o = it.optJSONObject(side) ?: return null
                        val cur = o.optJSONObject("current")?.optJSONObject("moneyLine")?.let { m -> m.str("american") ?: m.str("alternateDisplayValue") }
                        return cur?.replace("+", "")?.toDoubleOrNull() ?: o.opt("moneyLine")?.toString()?.toDoubleOrNull()
                    }
                    val red = ml("homeAthleteOdds"); val blue = ml("awayAthleteOdds")
                    if (red == null && blue == null) return@withContext null
                    fun fmt(d: Double) = (if (d > 0) "+" else "") + d.toLong()
                    FightOdds(it.optJSONObject("provider")?.str("name") ?: "DraftKings", red?.let(::fmt), blue?.let(::fmt),
                        if (red != null && blue != null && red != blue) red < blue else null)
                } catch (x: Exception) { null }
            }
        }
        odds[f.id] = System.currentTimeMillis() to v
        return v
    }
}
