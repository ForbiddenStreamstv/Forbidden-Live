package com.forbiddenstreams.tv.sports

import com.forbiddenstreams.tv.data.Http
import com.forbiddenstreams.tv.data.jsonObject
import com.forbiddenstreams.tv.data.str
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.async
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Leagues on the Sports tab, in the order shown. [groupName] is the provider's team-channel
 * group; [keywords] find a similarly named group when the exact one isn't there.
 * [query] is added to ESPN requests (college: all Division I games, not just the top 25).
 */
enum class League(
    val label: String,
    val icon: String,
    val espnPath: String,
    val groupName: String,
    val keywords: List<String>,
    val query: String = "",
    /** More ESPN leagues shown together (Soccer = MLS + Premier League + Champions League + Liga MX). */
    val extraPaths: List<String> = emptyList(),
) {
    NFL("NFL", "🏈", "football/nfl", "USA | NFL Teams", listOf("nfl")),
    NBA("NBA", "🏀", "basketball/nba", "USA | NBA Teams", listOf("nba")),
    WNBA("WNBA", "🏀", "basketball/wnba", "USA | WNBA Teams", listOf("wnba")),
    NHL("NHL", "🏒", "hockey/nhl", "USA | NHL Teams", listOf("nhl")),
    MLB("MLB", "⚾", "baseball/mlb", "USA | MLB Teams", listOf("mlb")),
    MLS("Soccer", "⚽", "soccer/usa.1", "USA | MLS Teams", listOf("mls", "soccer"),
        extraPaths = listOf("soccer/eng.1", "soccer/uefa.champions", "soccer/mex.1")),
    NCAAF("NCAAF", "🏈", "football/college-football", "USA | NCAAF Teams", listOf("ncaaf", "college football", "ncaa football"), "groups=80"),
    NCAAB("NCAA Men's Basketball", "🏀", "basketball/mens-college-basketball", "USA | NCAAB Teams", listOf("ncaab", "college basketball", "ncaa basketball"), "groups=50"),
    NCAAW("NCAA Women's Basketball", "🏀", "basketball/womens-college-basketball", "USA | NCAAW Teams", listOf("ncaaw", "women's college basketball", "ncaa women"), "groups=50"),
    NCAABASE("NCAA Baseball", "⚾", "baseball/college-baseball", "USA | NCAA Baseball Teams", listOf("college baseball", "ncaa baseball")),
    /** Dec 5: UFC events (fight cards, not team games — see sports/Ufc.kt). */
    UFC("UFC", "🥊", "mma/ufc", "USA | UFC", listOf("ufc", "mma")),
}

/** Dec 5: the sport's logo for the Sports tab (ESPN's league logos). */
val League.logoUrl: String get() = when (this) {
    League.NFL -> "https://a.espncdn.com/i/teamlogos/leagues/500/nfl.png"
    League.NBA -> "https://a.espncdn.com/i/teamlogos/leagues/500/nba.png"
    League.WNBA -> "https://a.espncdn.com/i/teamlogos/leagues/500/wnba.png"
    League.NHL -> "https://a.espncdn.com/i/teamlogos/leagues/500/nhl.png"
    League.MLB -> "https://a.espncdn.com/i/teamlogos/leagues/500/mlb.png"
    League.MLS -> "https://a.espncdn.com/i/teamlogos/leagues/500/mls.png"
    League.NCAAF -> "https://a.espncdn.com/i/espn/misc_logos/500/ncaa_football.png"
    League.NCAAB, League.NCAAW, League.NCAABASE -> "https://a.espncdn.com/i/espn/misc_logos/500/ncaa.png"
    League.UFC -> "https://a.espncdn.com/i/teamlogos/leagues/500/ufc.png"
}

/** The Sports tab's sports, UFC included (SPORTS_ORDER is the team sports). */
val DIAL_ORDER: List<League> get() = SPORTS_ORDER + League.UFC

/** The Sports tab's order (user, Nov 1 2026). */
val SPORTS_ORDER = listOf(
    League.NFL, League.NBA, League.NHL, League.MLB, League.MLS, League.WNBA,
    League.NCAAF, League.NCAAB, League.NCAAW, League.NCAABASE,
)

data class Team(
    val displayName: String,
    val nickname: String,
    val location: String,
    val abbreviation: String,
    val logo: String?,
    val score: String?,
    val winner: Boolean,
    /** Team colors from ESPN ("552583"), for the Sports jumbotron (Dec 1). */
    val color: String? = null,
    val altColor: String? = null,
)

/** Betting line (Dec 1). Spreads like "-3.5" / "+3.5" / "PK"; moneylines like "-175" / "+150"; total like "47.5". */
data class Odds(
    val provider: String,
    val details: String,
    val total: String?,
    val awaySpread: String?,
    val homeSpread: String?,
    val awayML: String?,
    val homeML: String?,
    /** true = home team favored, false = away, null = even / unknown. */
    val homeFav: Boolean?,
    /** Dec 1: in-game line (updated while the game is on). */
    val live: Boolean = false,
    /** Dec 1: the line from before the game, kept after ESPN stops showing it. */
    val pregame: Boolean = false,
    val at: Long = System.currentTimeMillis(),
)

/** Lines seen this session, so they stay once a game starts (Dec 1). */
object OddsMemory {
    val map = java.util.concurrent.ConcurrentHashMap<String, Odds>()
    val live = java.util.concurrent.ConcurrentHashMap<String, Odds>()
}

data class Game(
    val id: String,
    val start: Long,
    /** "pre", "in" or "post" */
    val state: String,
    val detail: String,
    val home: Team,
    val away: Team,
    val venue: String?,
    val networks: List<String>,
    /** Dec 1: the betting line from ESPN's scoreboard (spread, total, moneyline), when it has one. */
    val odds: Odds? = null,
    /** Dec 5: which team's TV each network is — "home", "away" or "national" (from ESPN's broadcast markets). */
    val networkSides: Map<String, String> = emptyMap(),
) {
    val isLive get() = state == "in"
    val isFinal get() = state == "post"
}

object Espn {
    private fun dayKey(d: Date) = SimpleDateFormat("yyyyMMdd", Locale.US).format(d)

    fun dayKey(millis: Long) = dayKey(Date(millis))

    private fun shiftDays(days: Int): Date = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, days) }.time

    /**
     * Games from [fromDays] to [toDays] around today, grouped by local day key (yyyyMMdd).
     * ESPN rejects date ranges ("Failed to get events endpoint"), so each day is fetched
     * on its own, all at the same time.
     */
    suspend fun week(league: League, fromDays: Int = -3, toDays: Int = 3): Map<String, List<Game>> = if (league == League.UFC) emptyMap() else
        days(league, (fromDays..toDays).toList()).groupBy { dayKey(it.start) }.also { if (fromDays == -3 && toDays == 3) weeks[league] = it }

    /** The last full week fetched for a league (shown straight away when the Sports tab opens again). */
    private val weeks = java.util.concurrent.ConcurrentHashMap<League, Map<String, List<Game>>>()
    fun cachedWeek(league: League): Map<String, List<Game>>? = weeks[league]

    private suspend fun days(league: League, offsets: List<Int>): List<Game> = coroutineScope {
        val results = offsets.map { d ->
            async { runCatching { fetch(league, "dates=${dayKey(shiftDays(d))}") } }
        }.awaitAll()
        if (results.all { it.isFailure }) throw results.first().exceptionOrNull()!!
        results.flatMap { it.getOrDefault(emptyList()) }.distinctBy { it.id }.sortedBy { it.start }
    }

    /** Next game start time after the given window, or null if none found. */
    suspend fun nextGameAfter(league: League, afterDays: Int = 3): Long? {
        val now = System.currentTimeMillis()
        try {
            days(league, ((afterDays + 1)..(afterDays + 14)).toList()).firstOrNull { it.start > now }?.let { return it.start }
        } catch (e: Exception) { /* fall through to the calendar */ }
        // Off-season: look through the league calendar for the next game day.
        val j = jsonObject(Http.getFast(url(league, ""))) ?: return null
        var best: Long? = null
        fun scan(any: Any?) {
            when (any) {
                is JSONArray -> for (i in 0 until any.length()) scan(any.opt(i))
                is JSONObject -> { val k = any.keys(); while (k.hasNext()) scan(any.opt(k.next())) }
                is String -> parseTime(any)?.let { t -> if (t > now && (best == null || t < best!!)) best = t }
            }
        }
        scan(j.optJSONArray("leagues")?.optJSONObject(0)?.opt("calendar"))
        return best
    }

    private fun url(league: League, query: String, path: String = league.espnPath): String {
        val q = listOf(query, league.query).filter { it.isNotEmpty() }.joinToString("&")
        return "https://site.api.espn.com/apis/site/v2/sports/$path/scoreboard" + if (q.isEmpty()) "" else "?$q&limit=300"
    }

    private val recent = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, List<Game>>>()

    /** One ESPN day for a league; the same answer is reused for 20 s (Nov 13: fewer downloads, quicker screens). */
    private suspend fun fetch(league: League, query: String): List<Game> {
        val key = league.name + "|" + query
        val now = System.currentTimeMillis()
        recent[key]?.let { (t, v) -> if (now - t < 20_000) return v }
        val v = withContext(Dispatchers.Default) { fetchNow(league, query) }
        recent[key] = now to v
        return v
    }

    private suspend fun fetchNow(league: League, query: String): List<Game> {
        val out = ArrayList<Game>()
        var ok = false
        for (path in listOf(league.espnPath) + league.extraPaths) {
            val j = try { jsonObject(Http.getFast(url(league, query, path))) } catch (e: Exception) { if (path == league.espnPath) throw e else null } ?: continue
            ok = true
            val events = j.optJSONArray("events") ?: continue
            for (i in 0 until events.length()) {
                val ev = events.optJSONObject(i) ?: continue
                // Dec 5: one odd game can't wipe out the whole league's list.
                try { parseGame(ev)?.let { out += it } } catch (e: Exception) { }
            }
        }
        if (!ok) return emptyList()
        return out.distinctBy { it.id }.sortedBy { it.start }
    }

    private fun parseGame(ev: JSONObject): Game? {
        val comp = ev.optJSONArray("competitions")?.optJSONObject(0) ?: return null
        val competitors = comp.optJSONArray("competitors") ?: return null
        var home: Team? = null
        var away: Team? = null
        for (i in 0 until competitors.length()) {
            val c = competitors.optJSONObject(i) ?: continue
            val t = c.optJSONObject("team") ?: continue
            val team = Team(
                displayName = t.str("displayName") ?: t.str("name") ?: "?",
                nickname = t.str("name") ?: t.str("shortDisplayName") ?: "",
                location = t.str("location") ?: "",
                abbreviation = t.str("abbreviation") ?: "",
                logo = t.str("logo"),
                score = c.str("score"),
                winner = c.optBoolean("winner", false),
                color = t.str("color"),
                altColor = t.str("alternateColor"),
            )
            if (c.str("homeAway") == "home") home = team else away = team
        }
        val status = (comp.optJSONObject("status") ?: ev.optJSONObject("status"))?.optJSONObject("type")
        val networks = LinkedHashSet<String>()
        val sides = HashMap<String, String>()
        comp.optJSONArray("broadcasts")?.let { b ->
            for (i in 0 until b.length()) {
                val o = b.optJSONObject(i) ?: continue
                val names = o.optJSONArray("names") ?: continue
                val mk = (o.opt("market") as? String ?: (o.opt("market") as? JSONObject)?.str("type"))?.lowercase(Locale.US)
                for (k in 0 until names.length()) names.optString(k).takeIf { it.isNotBlank() }?.let { networks += it; if (mk != null) sides.putIfAbsent(it, mk) }
            }
        }
        comp.optJSONArray("geoBroadcasts")?.let { b ->
            for (i in 0 until b.length()) {
                val o = b.optJSONObject(i) ?: continue
                val mk = o.optJSONObject("market")?.str("type")?.lowercase(Locale.US)
                o.optJSONObject("media")?.str("shortName")?.let { networks += it; if (mk != null) sides.putIfAbsent(it, mk) }
            }
        }
        val venueObj = comp.optJSONObject("venue")
        val city = venueObj?.optJSONObject("address")?.let { a ->
            listOfNotNull(a.str("city"), a.str("state")).joinToString(", ").ifEmpty { null }
        }
        val venue = venueObj?.str("fullName")?.let { name -> if (city != null) "$name · $city" else name }
        return Game(
            id = ev.str("id") ?: return null,
            start = parseTime(ev.str("date") ?: comp.str("date") ?: return null) ?: return null,
            state = status?.str("state") ?: "pre",
            detail = status?.str("shortDetail") ?: status?.str("detail") ?: "",
            home = home ?: return null,
            away = away ?: return null,
            venue = venue,
            networks = networks.toList(),
            networkSides = sides,
            odds = (try { parseOdds(comp, home!!, away!!) } catch (e: Exception) { null })
                ?.also { o -> ev.str("id")?.let { OddsMemory.map[it] = o } }
                ?: ev.str("id")?.let { OddsMemory.map[it]?.copy(pregame = true) },
        )
    }

    /**
     * Dec 1 ("keep live odds as games are playing"): the in-game line from ESPN's odds feed for one game.
     * Prefers a provider with "live" in its name and its "current" numbers; else the freshest line it has.
     */
    suspend fun liveOdds(league: League, g: Game): Odds? = withContext(Dispatchers.IO) {
        for (path in listOf(league.espnPath) + league.extraPaths) {
            val sport = path.substringBefore('/'); val lg = path.substringAfter('/')
            val j = try { jsonObject(Http.getFast("https://sports.core.api.espn.com/v2/sports/$sport/leagues/$lg/events/${g.id}/competitions/${g.id}/odds?limit=50")) } catch (e: Exception) { null } ?: continue
            val items = j.optJSONArray("items") ?: continue
            val list = (0 until items.length()).mapNotNull { items.optJSONObject(it) }
            if (list.isEmpty()) continue
            val pick = list.firstOrNull { (it.optJSONObject("provider")?.str("name") ?: "").contains("live", true) } ?: list.first()
            val o = try { parseCoreOdds(pick, g.home, g.away) } catch (e: Exception) { null } ?: continue
            return@withContext o.copy(live = true).also { OddsMemory.live[g.id] = it }
        }
        null
    }

    /** One provider from the core odds feed: "current" numbers when there, else the plain fields. */
    private fun parseCoreOdds(o: JSONObject, home: Team, away: Team): Odds? {
        fun cur(side: String, key: String): Double? {
            val t = o.optJSONObject(side) ?: return null
            val c = t.optJSONObject("current")?.optJSONObject(key)
            return num(c?.opt("american")) ?: num(c?.opt("alternateDisplayValue")) ?: num(c?.opt("value"))
        }
        val homeML = cur("homeTeamOdds", "moneyLine") ?: num(o.optJSONObject("homeTeamOdds")?.opt("moneyLine"))
        val awayML = cur("awayTeamOdds", "moneyLine") ?: num(o.optJSONObject("awayTeamOdds")?.opt("moneyLine"))
        var homeSp = cur("homeTeamOdds", "pointSpread")
        var awaySp = cur("awayTeamOdds", "pointSpread")
        val total = o.optJSONObject("current")?.optJSONObject("total")?.let { num(it.opt("alternateDisplayValue")) ?: num(it.opt("american")) }
            ?: num(o.opt("overUnder"))
        if (homeSp == null || awaySp == null) {
            val sp = num(o.opt("spread"))
            val homeFavFlag = o.optJSONObject("homeTeamOdds")?.optBoolean("favorite", false) == true
            val awayFavFlag = o.optJSONObject("awayTeamOdds")?.optBoolean("favorite", false) == true
            if (sp != null) {
                val a = Math.abs(sp)
                when {
                    homeFavFlag -> { homeSp = -a; awaySp = a }
                    awayFavFlag -> { awaySp = -a; homeSp = a }
                    else -> { homeSp = sp; awaySp = -sp }
                }
            }
        }
        if (total == null && homeSp == null && homeML == null) return null
        val hs = homeSp; val asp = awaySp
        val homeFav = when {
            hs != null && hs != 0.0 -> hs < 0
            homeML != null && awayML != null && homeML != awayML -> homeML < awayML
            else -> null
        }
        return Odds(o.optJSONObject("provider")?.str("name") ?: "ESPN BET", o.str("details").orEmpty(), total?.let { fmtTotal(it) },
            asp?.let { fmtLine(it) }, hs?.let { fmtLine(it) }, awayML?.let { fmtML(it) }, homeML?.let { fmtML(it) }, homeFav)
    }

    private fun num(x: Any?): Double? = when (x) {
        is Number -> x.toDouble()
        is String -> x.trim().removePrefix("o").removePrefix("u").removePrefix("O").removePrefix("U").replace("+", "").toDoubleOrNull()
        else -> null
    }
    private fun fmtLine(d: Double): String = when {
        d == 0.0 -> "PK"
        d == Math.floor(d) -> (if (d > 0) "+" else "") + d.toLong()
        else -> (if (d > 0) "+" else "") + d
    }
    private fun fmtML(d: Double): String = (if (d > 0) "+" else "") + d.toLong()
    private fun fmtTotal(d: Double): String = if (d == Math.floor(d)) d.toLong().toString() else d.toString()

    /** ESPN's odds: the classic fields (details "KC -3.5", overUnder, moneyLine) and the newer close/open blocks. */
    private fun parseOdds(comp: JSONObject, home: Team, away: Team): Odds? {
        val arr = comp.optJSONArray("odds") ?: return null
        val o = arr.optJSONObject(0) ?: return null
        val provider = o.optJSONObject("provider")?.str("name") ?: "ESPN BET"
        val details = o.str("details").orEmpty()
        fun closeOf(block: String, side: String, key: String): Any? =
            o.optJSONObject(block)?.optJSONObject(side)?.let { s -> (s.optJSONObject("close") ?: s.optJSONObject("open"))?.opt(key) }
        // Total
        val total = num(o.opt("overUnder")) ?: num(closeOf("total", "over", "line"))
        // Moneylines
        val homeML = num(o.optJSONObject("homeTeamOdds")?.opt("moneyLine")) ?: num(closeOf("moneyline", "home", "odds"))
        val awayML = num(o.optJSONObject("awayTeamOdds")?.opt("moneyLine")) ?: num(closeOf("moneyline", "away", "odds"))
        // Spreads: from the point-spread block, else from "details" ("KC -3.5" / "EVEN").
        var homeSp = num(closeOf("pointSpread", "home", "line"))
        var awaySp = num(closeOf("pointSpread", "away", "line"))
        if (homeSp == null || awaySp == null) {
            val m = Regex("^([A-Za-z0-9&.' ]+?)\\s+([-+]?\\d+(?:\\.\\d+)?)$").find(details.trim())
            if (details.trim().equals("EVEN", true) || details.trim().equals("PK", true)) { homeSp = 0.0; awaySp = 0.0 }
            else if (m != null) {
                val who = m.groupValues[1].trim(); val line = m.groupValues[2].toDouble()
                val isHome = who.equals(home.abbreviation, true) || who.equals(home.nickname, true) || who.equals(home.displayName, true)
                val isAway = who.equals(away.abbreviation, true) || who.equals(away.nickname, true) || who.equals(away.displayName, true)
                if (isHome) { homeSp = line; awaySp = -line } else if (isAway) { awaySp = line; homeSp = -line }
            } else num(o.opt("spread"))?.let { sp -> homeSp = sp; awaySp = -sp }
        }
        if (total == null && homeSp == null && homeML == null && details.isBlank()) return null
        val homeFav = when {
            homeSp != null && homeSp != 0.0 -> homeSp!! < 0
            homeML != null && awayML != null && homeML != awayML -> homeML < awayML
            else -> null
        }
        return Odds(provider, details, total?.let { fmtTotal(it) }, awaySp?.let { fmtLine(it) }, homeSp?.let { fmtLine(it) },
            awayML?.let { fmtML(it) }, homeML?.let { fmtML(it) }, homeFav)
    }

    private val formats = listOf("yyyy-MM-dd'T'HH:mm'Z'", "yyyy-MM-dd'T'HH:mm:ss'Z'", "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'")

    private fun parseTime(s: String): Long? {
        for (f in formats) {
            try {
                val fmt = SimpleDateFormat(f, Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC"); isLenient = false }
                return fmt.parse(s)?.time
            } catch (e: Exception) { /* try next */ }
        }
        return null
    }
}
