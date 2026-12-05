package com.forbiddenstreams.tv.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.forbiddenstreams.tv.R
import com.forbiddenstreams.tv.data.Session
import com.forbiddenstreams.tv.sports.Espn
import com.forbiddenstreams.tv.sports.FavTeams
import com.forbiddenstreams.tv.sports.Game
import com.forbiddenstreams.tv.sports.League
import com.forbiddenstreams.tv.sports.SPORTS_ORDER
import com.forbiddenstreams.tv.sports.SportOrder
import com.forbiddenstreams.tv.sports.Team
import com.forbiddenstreams.tv.sports.logoUrl
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

private val Led = Color(0xFF9CFF5A)
private val LiveRed = Color(0xFFFF3B3B)
private val Gold = Color(0xFFFFC83D)
private val Ink = Color(0xFF050906)
private val RowBg = Color(0xCC0B130C)
private val RowHi = Color(0xFF16261A)

private fun dayKeyOffset(d: Int): String =
    Espn.dayKey(Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, d) }.timeInMillis)

private fun hexColor(hex: String?): Color? = try {
    if (hex.isNullOrBlank()) null else Color(android.graphics.Color.parseColor("#" + hex.trim().removePrefix("#")))
} catch (e: Exception) { null }

/** A team's color for the jumbotron: its main color, or its other color when the main one is near black / white. */
private fun teamColor(t: Team): Color {
    val main = hexColor(t.color)
    val alt = hexColor(t.altColor)
    fun ok(c: Color?) = c != null && c.luminance() in 0.025f..0.75f
    return when {
        ok(main) -> main!!
        ok(alt) -> alt!!
        else -> Color(0xFF2E7D1A)
    }
}

/**
 * Sports tab, remade Dec 1 2026 ("make it different than anything else") — GAME DAY CONTROL ROOM:
 *  - across the top, the sports dial (every league with its live count; ⭐ sets your teams),
 *  - on the left, the day's game timeline: a glowing spine with LIVE NOW / UP NEXT / FINAL,
 *  - on the right, the JUMBOTRON: the highlighted game split diagonally in the two teams' colors,
 *    giant logos, an LED score with scan lines, the networks, and what OK does.
 * OK: live / upcoming game = its streams; finished game = its highlights (no replays).
 */
@Composable
fun SportsTab(open: Pair<League, String>? = null, onOpened: () -> Unit = {}, enter: Int = 0) {
    val context = LocalContext.current
    val sp = remember { context.getSharedPreferences("forbidden_streams", android.content.Context.MODE_PRIVATE) }
    // Dec 5 ("always start at the first one in the list"): the Sports tab opens on the first sport of your order.
    var leagueName by remember { mutableStateOf(com.forbiddenstreams.tv.sports.SportOrder.get(context).first().name) }
    val league = League.entries.firstOrNull { it.name == leagueName } ?: SPORTS_ORDER.first()
    val scope = rememberCoroutineScope()
    val favV = FavTeams.version

    // Today's games for every league (dial counts), refreshed every minute.
    val today by produceState<Map<League, List<Game>>>(emptyMap()) {
        while (true) {
            value = try {
                coroutineScope {
                    SPORTS_ORDER.map { l -> async { l to (try { Espn.week(l, 0, 0).values.flatten() } catch (e: Exception) { emptyList() }) } }
                        .awaitAll().toMap()
                }
            } catch (e: Exception) { value }
            delay(60_000)
        }
    }
    var dayOff by remember(league) { mutableStateOf(0) }
    val day = dayKeyOffset(dayOff)
    var loadFailed by remember(league) { mutableStateOf(false) }
    val week by produceState<Map<String, List<Game>>?>(Espn.cachedWeek(league), league) {
        if (value == null) {
            val t = kotlinx.coroutines.withTimeoutOrNull(10_000) { try { Espn.week(league, 0, 0) } catch (e: Exception) { null } }
            if (t != null) value = t
        }
        while (true) {
            val w = kotlinx.coroutines.withTimeoutOrNull(15_000) { try { Espn.week(league) } catch (e: Exception) { null } }
            if (w != null) { value = w; loadFailed = false; delay(30_000) }
            else { loadFailed = value == null; delay(5_000) }
        }
    }
    LaunchedEffect(open) { open?.let { leagueName = it.first.name } }

    var pick by remember { mutableStateOf<Pair<League, Game>?>(null) }
    var favOpen by remember { mutableStateOf(false) }
    LaunchedEffect(open, week) {
        val o = open ?: return@LaunchedEffect
        val g = week?.values?.flatten()?.firstOrNull { it.id == o.second } ?: return@LaunchedEffect
        val k = Espn.dayKey(g.start)
        (-3..3).firstOrNull { dayKeyOffset(it) == k }?.let { dayOff = it }
        pick = o.first to g; onOpened()
    }

    // Your own sport order (hold OK on a sport → ◀ ▶ to move → OK to set). Home follows it.
    val order = remember { androidx.compose.runtime.mutableStateListOf<League>().apply { addAll(SportOrder.get(context)) } }
    var moving by remember { mutableStateOf<League?>(null) }
    var heldFromLong by remember { mutableStateOf(false) }
    var swallowUp by remember { mutableStateOf(false) }
    fun setOrder() { SportOrder.set(context, order.toList()); moving = null }

    val dialReq = remember { com.forbiddenstreams.tv.sports.DIAL_ORDER.associateWith { FocusRequester() } }
    val ufcFirst = remember { FocusRequester() }
    val dayReq = remember { FocusRequester() }
    val firstGameReq = remember { FocusRequester() }
    // Dec 5: My Teams stays put; the sports slide under it — the highlighted one moves to the front.
    val dialState = rememberLazyListState()
    fun focusDial() { scope.launch {
        order.indexOf(league).takeIf { it >= 0 }?.let { try { dialState.scrollToItem(it) } catch (e: Exception) { } }
        repeat(8) { delay(50); try { dialReq[league]?.requestFocus(); return@launch } catch (e: Exception) { } }
    } }
    /** After a sport moves: keep it on screen and highlighted. */
    fun keepMoving(l: League) { scope.launch {
        delay(20)
        val i = order.indexOf(l)
        if (i >= 0) try { dialState.animateScrollToItem(i) } catch (e: Exception) { }
        repeat(8) { try { dialReq[l]?.requestFocus(); return@launch } catch (e: Exception) { delay(40) } }
    } }
    fun focusDay(): Boolean = try { if (league == League.UFC) ufcFirst.requestFocus() else dayReq.requestFocus(); true } catch (e: Exception) { false }

    val firstEnter = remember { enter }
    LaunchedEffect(enter) { if (enter != firstEnter) focusDial() }
    val goIn: () -> Boolean = { try { dialReq[league]?.requestFocus(); true } catch (e: Exception) { focusDial(); true } }
    DisposableEffect(Unit) {
        TabDown.handler = goIn
        onDispose { if (TabDown.handler === goIn) TabDown.handler = null }
    }

    val games = week?.get(day).orEmpty()
    val sorted = remember(games, favV) {
        games.distinctBy { it.id }.sortedWith(compareBy(
            { if (it.isLive) 0 else if (it.isFinal) 2 else 1 },
            { if (FavTeams.inGame(context, league, it)) 0 else 1 },
            { if (it.isFinal) -it.start else it.start },
        ))
    }
    var focusedId by remember(league, day) { mutableStateOf<String?>(null) }
    val shown = sorted.firstOrNull { it.id == focusedId } ?: sorted.firstOrNull()

    fun activate(g: Game) {
        if (g.isFinal) {
            if (highlightsOffered(g)) openHighlights(context, league, g)
            else toast(context, "Highlights are only kept for games from the last 2 days")
        } else pick = league to g
    }

    Column(Modifier.fillMaxSize().forbiddenBackdrop().padding(top = 14.dp)) {
        // ---------------- Sports dial ----------------
        Row(
            Modifier.fillMaxWidth().padding(start = 22.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DialPill(
                icon = "⭐", name = "My Teams", live = 0, selected = false, moving = false, gold = true,
                modifier = Modifier.onPreviewKeyEvent { ev ->
                    if (ev.nativeKeyEvent.action == android.view.KeyEvent.ACTION_DOWN && ev.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_DPAD_DOWN) focusDay() else false
                },
                onFocus = {}, onClick = { favOpen = true }, onLongClick = {},
            )
            Spacer(Modifier.width(12.dp))
            Box(Modifier.width(2.dp).height(34.dp).background(Gold.copy(alpha = 0.5f), RoundedCornerShape(1.dp)))
            Spacer(Modifier.width(4.dp))
            androidx.compose.foundation.lazy.LazyRow(
                state = dialState,
                modifier = Modifier.weight(1f).height(66.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
                contentPadding = PaddingValues(start = 10.dp, end = 300.dp),
            ) {
                items(order.size, key = { order[it].name }) { idx ->
                    val l = order[idx]
                    val tg = today[l].orEmpty()
                    DialPill(
                        icon = l.icon, logo = l.logoUrl, name = railName(l),
                        live = if (l == League.UFC) com.forbiddenstreams.tv.sports.Ufc.cached.orEmpty().count { it.isLive } else tg.count { it.isLive }, selected = l == league, moving = moving == l, gold = false,
                        modifier = Modifier.focusRequester(dialReq.getValue(l)).onPreviewKeyEvent { ev ->
                            val ne = ev.nativeKeyEvent
                            val ok = ne.keyCode == android.view.KeyEvent.KEYCODE_DPAD_CENTER || ne.keyCode == android.view.KeyEvent.KEYCODE_ENTER ||
                                ne.keyCode == android.view.KeyEvent.KEYCODE_NUMPAD_ENTER
                            if (moving == l) {
                                if (ne.action == android.view.KeyEvent.ACTION_DOWN) {
                                    when {
                                        ne.keyCode == android.view.KeyEvent.KEYCODE_DPAD_LEFT -> {
                                            val i = order.indexOf(l); if (i > 0) { order.removeAt(i); order.add(i - 1, l) }
                                            keepMoving(l)
                                        }
                                        ne.keyCode == android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> {
                                            val i = order.indexOf(l); if (i in 0 until order.size - 1) { order.removeAt(i); order.add(i + 1, l) }
                                            keepMoving(l)
                                        }
                                        ok && ne.repeatCount == 0 && !heldFromLong -> { setOrder(); swallowUp = true }
                                        ne.keyCode == android.view.KeyEvent.KEYCODE_BACK -> setOrder()
                                    }
                                    true
                                } else {
                                    if (ok && heldFromLong) heldFromLong = false
                                    if (ok && swallowUp) swallowUp = false
                                    ok || ne.keyCode == android.view.KeyEvent.KEYCODE_BACK || ne.keyCode == android.view.KeyEvent.KEYCODE_DPAD_LEFT ||
                                        ne.keyCode == android.view.KeyEvent.KEYCODE_DPAD_RIGHT || ne.keyCode == android.view.KeyEvent.KEYCODE_DPAD_UP ||
                                        ne.keyCode == android.view.KeyEvent.KEYCODE_DPAD_DOWN
                                }
                            } else if (ok && swallowUp && ne.action == android.view.KeyEvent.ACTION_UP) { swallowUp = false; true }
                            else if (ne.action == android.view.KeyEvent.ACTION_DOWN && ne.keyCode == android.view.KeyEvent.KEYCODE_DPAD_DOWN) focusDay()
                            else false
                        },
                        onFocus = {
                            if (moving == null) {
                                if (leagueName != l.name) { leagueName = l.name; sp.edit().putString("sports_league", l.name).apply() }
                                val i = order.indexOf(l)
                                if (i >= 0) scope.launch { try { dialState.animateScrollToItem(i) } catch (e: Exception) { } }
                            }
                        },
                        onClick = { if (moving == null) focusDay() },
                        onLongClick = { if (moving == null) { moving = l; heldFromLong = true } },
                    )
                }
            }
        }
        if (moving != null) Text("Moving ${moving!!.icon} ${railName(moving!!)}  —  ◀ ▶ to move it, OK to set it here",
            color = Gold, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 26.dp, top = 2.dp))

        if (league == League.UFC) UfcTab(ufcFirst, onUp = { focusDial() })
        else Row(Modifier.fillMaxSize().padding(start = 22.dp, end = 26.dp, top = 10.dp, bottom = 18.dp)) {
            // ---------------- Timeline ----------------
            Column(Modifier.weight(0.42f).fillMaxHeight()) {
                DaySwitch(dayOff, day, sorted, dayReq,
                    onShift = { d -> val n = (dayOff + d).coerceIn(-3, 3); if (n != dayOff) { dayOff = n; true } else false },
                    onUp = { focusDial() })
                Spacer(Modifier.height(10.dp))
                when {
                    week == null && loadFailed -> MessageBox("Can't reach the scoreboard", "Trying again every few seconds.")
                    week == null -> LoadingBox("Loading ${league.label}")
                    else -> {
                        val listState = rememberLazyListState()
                        LaunchedEffect(league, day) { try { listState.scrollToItem(0) } catch (e: Exception) { } }
                        val live = sorted.filter { it.isLive }
                        val next = sorted.filter { !it.isLive && !it.isFinal }
                        val done = sorted.filter { it.isFinal }
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(top = 2.dp, bottom = 30.dp, end = 6.dp),
                        ) {
                            if (league == League.NFL) item(key = "redzone") { RedZoneRow() }
                            if (sorted.isEmpty()) item(key = "none") {
                                Text(if (dayOff == 0) "No ${league.label} games today" else "No ${league.label} games this day",
                                    color = FS.TextDim, fontSize = 18.sp, modifier = Modifier.padding(start = 12.dp, top = 30.dp))
                            }
                            var first = true
                            listOf(Triple("● LIVE NOW", LiveRed, live), Triple("UP NEXT", Led, next), Triple("FINAL  ·  HIGHLIGHTS", FS.TextDim, done))
                                .forEach { (title, col, list) ->
                                    if (list.isEmpty()) return@forEach
                                    item(key = "h_$title") { SectionMark(title, col, list.size) }
                                    list.forEach { g ->
                                        val isFirst = first
                                        first = false
                                        item(key = g.id) {
                                            TimelineRow(
                                                league, g, fav = FavTeams.inGame(context, league, g), selected = shown?.id == g.id,
                                                modifier = Modifier.then(if (isFirst) Modifier.focusRequester(firstGameReq) else Modifier)
                                                    .onPreviewKeyEvent { ev ->
                                                        if (isFirst && league != League.NFL && ev.nativeKeyEvent.action == android.view.KeyEvent.ACTION_DOWN &&
                                                            ev.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_DPAD_UP) focusDay() else false
                                                    },
                                                onFocus = { focusedId = g.id },
                                                onClick = { activate(g) },
                                            )
                                        }
                                    }
                                }
                        }
                    }
                }
            }
            Spacer(Modifier.width(22.dp))
            // ---------------- Jumbotron ----------------
            Box(Modifier.weight(0.58f).fillMaxHeight()) {
                AnimatedContent(
                    targetState = shown,
                    transitionSpec = { fadeIn(tween(260)) togetherWith fadeOut(tween(200)) },
                    contentKey = { it?.id },
                    label = "jumbo",
                ) { g ->
                    if (g == null) JumboEmpty(league, week == null)
                    else Jumbotron(league, g, fav = FavTeams.inGame(context, league, g))
                }
            }
        }
    }
    pick?.let { (l, g) -> GameChannelsDialog(l, g, onClose = { pick = null }) }
    if (favOpen) FavoriteTeamsDialog(onClose = { favOpen = false; focusDial() })
}

/** Dec 5: a sport's logo; its emoji shows only if the picture can't load. */
@Composable
fun LeagueLogo(url: String, emoji: String, modifier: Modifier) {
    coil.compose.SubcomposeAsyncImage(
        model = url, contentDescription = null, modifier = modifier,
        error = { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(emoji, fontSize = 18.sp) } },
    )
}

/** One sport on the dial: logo, name and a red live count. */
@Composable
private fun DialPill(
    icon: String, logo: String? = null, name: String, live: Int, selected: Boolean, moving: Boolean, gold: Boolean,
    modifier: Modifier, onFocus: () -> Unit, onClick: () -> Unit, onLongClick: () -> Unit,
) {
    val shape = RoundedCornerShape(50)
    Surface(
        onClick = onClick, onLongClick = onLongClick,
        modifier = modifier.height(50.dp).width(200.dp).onFocusChanged { if (it.isFocused) onFocus() },
        shape = ClickableSurfaceDefaults.shape(shape = shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = when { gold -> Color(0x22FFC83D); selected -> Color(0xFF123018); else -> Color(0x99070D08) },
            contentColor = when { gold -> Gold; selected -> Led; else -> FS.Text },
            focusedContainerColor = when { moving -> Gold; gold -> Gold; else -> FS.Green }, focusedContentColor = Color.Black,
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(if (selected) 2.dp else 1.dp, when { gold -> Color(0x88FFC83D); selected -> FS.Green; else -> Color(0xFF1C2E20) }), shape = shape),
            focusedBorder = Border(BorderStroke(2.dp, Color.White), shape = shape),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.08f),
    ) {
        Row(Modifier.padding(horizontal = 18.dp).fillMaxHeight(), verticalAlignment = Alignment.CenterVertically) {
            if (logo != null) LeagueLogo(logo, icon, Modifier.size(30.dp)) else Text(icon, fontSize = 20.sp)
            Spacer(Modifier.width(10.dp))
            Text(name, fontSize = 16.sp, fontWeight = FontWeight.Black, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (moving) { Spacer(Modifier.width(8.dp)); Text("◀ ▶", fontSize = 14.sp, fontWeight = FontWeight.Black) }
            else if (live > 0) {
                Spacer(Modifier.width(8.dp))
                Text("$live", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Black,
                    modifier = Modifier.background(LiveRed, RoundedCornerShape(50)).padding(horizontal = 7.dp, vertical = 1.dp))
            }
        }
    }
}

private fun railName(l: League) = when (l) {
    League.NCAAB -> "NCAA Men's BB"
    League.NCAAW -> "NCAA Women's BB"
    League.NCAABASE -> "NCAA Baseball"
    League.UFC -> "UFC"
    else -> l.label
}

/** "◀  TODAY · TUE DEC 1  ▶" — ◀ ▶ step through 3 days back to 3 days ahead. */
@Composable
private fun DaySwitch(off: Int, day: String, games: List<Game>, req: FocusRequester, onShift: (Int) -> Boolean, onUp: () -> Unit) {
    val label = when (off) { 0 -> "TODAY"; -1 -> "YESTERDAY"; 1 -> "TOMORROW"; else -> null }
    val date = try { SimpleDateFormat("EEE MMM d", Locale.US).format(SimpleDateFormat("yyyyMMdd", Locale.US).parse(day)!!).uppercase(Locale.US) } catch (e: Exception) { day }
    val shape = RoundedCornerShape(14.dp)
    var focused by remember { mutableStateOf(false) }
    Surface(
        onClick = {},
        modifier = Modifier.fillMaxWidth().height(58.dp).focusRequester(req).onFocusChanged { focused = it.isFocused }
            .onPreviewKeyEvent { ev ->
                if (ev.nativeKeyEvent.action != android.view.KeyEvent.ACTION_DOWN) return@onPreviewKeyEvent false
                when (ev.nativeKeyEvent.keyCode) {
                    android.view.KeyEvent.KEYCODE_DPAD_LEFT -> onShift(-1)
                    android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> { onShift(1); true }
                    android.view.KeyEvent.KEYCODE_DPAD_UP -> { onUp(); true }
                    else -> false
                }
            },
        shape = ClickableSurfaceDefaults.shape(shape = shape),
        colors = ClickableSurfaceDefaults.colors(containerColor = Color(0xCC07100A), focusedContainerColor = Color(0xFF0F2414)),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(1.dp, Color(0xFF1C2E20)), shape = shape),
            focusedBorder = Border(BorderStroke(2.dp, FS.Green), shape = shape),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.02f),
    ) {
        Row(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("◀", color = if (off > -3) (if (focused) Led else FS.TextDim) else Color(0x33FFFFFF), fontSize = 18.sp, fontWeight = FontWeight.Black)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(label ?: date, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Black, letterSpacing = 2.sp, maxLines = 1)
                Text(if (label != null) date else "${games.size} games", color = FS.TextDim, fontSize = 12.sp, letterSpacing = 1.sp, maxLines = 1)
            }
            val lv = games.count { it.isLive }
            if (lv > 0) Text("$lv LIVE", color = LiveRed, fontSize = 14.sp, fontWeight = FontWeight.Black, modifier = Modifier.padding(end = 10.dp))
            Text("${games.size}", color = Led, fontSize = 22.sp, fontWeight = FontWeight.Black, fontFamily = FontFamily.Monospace)
            Spacer(Modifier.width(14.dp))
            Text("▶", color = if (off < 3) (if (focused) Led else FS.TextDim) else Color(0x33FFFFFF), fontSize = 18.sp, fontWeight = FontWeight.Black)
        }
    }
}

@Composable
private fun SectionMark(title: String, color: Color, n: Int) {
    Row(Modifier.fillMaxWidth().padding(start = 6.dp, top = 14.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = color, fontSize = 13.sp, fontWeight = FontWeight.Black, letterSpacing = 2.sp)
        Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f).height(1.dp).background(Brush.horizontalGradient(listOf(color.copy(alpha = 0.6f), Color.Transparent))))
        Spacer(Modifier.width(8.dp))
        Text("$n", color = color, fontSize = 13.sp, fontWeight = FontWeight.Black)
    }
}

/** A game on the timeline: time / status, a dot on the glowing spine, both teams stacked with the score. */
@Composable
private fun TimelineRow(l: League, g: Game, fav: Boolean, selected: Boolean, modifier: Modifier, onFocus: () -> Unit, onClick: () -> Unit) {
    val pulse = rememberInfiniteTransition(label = "p").animateFloat(0.35f, 1f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "a")
    val spine = when { g.isLive -> LiveRed; g.isFinal -> Color(0xFF3A4A3D); else -> FS.Green }
    Row(Modifier.fillMaxWidth().height(92.dp), verticalAlignment = Alignment.CenterVertically) {
        // Time / status
        Column(Modifier.width(78.dp), horizontalAlignment = Alignment.End) {
            when {
                g.isLive -> {
                    Text("LIVE", color = LiveRed, fontSize = 14.sp, fontWeight = FontWeight.Black, letterSpacing = 1.sp)
                    Text(g.detail, color = FS.Text, fontSize = 11.sp, maxLines = 2, textAlign = TextAlign.End, overflow = TextOverflow.Ellipsis)
                }
                g.isFinal -> {
                    Text("FINAL", color = FS.TextDim, fontSize = 13.sp, fontWeight = FontWeight.Black, letterSpacing = 1.sp)
                    if (highlightsOffered(g)) Text("▶ HL", color = Led, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
                else -> {
                    val t = Fmt.time(g.start)
                    Text(t.substringBefore(" "), color = Led, fontSize = 18.sp, fontWeight = FontWeight.Black, fontFamily = FontFamily.Monospace)
                    if (t.contains(" ")) Text(t.substringAfter(" "), color = FS.TextDim, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        // Spine with a dot
        Box(Modifier.width(30.dp).fillMaxHeight(), contentAlignment = Alignment.Center) {
            Box(Modifier.width(2.dp).fillMaxHeight().background(spine.copy(alpha = 0.45f)))
            Box(Modifier.size(if (selected) 16.dp else 12.dp).alpha(if (g.isLive) pulse.value else 1f)
                .background(spine, RoundedCornerShape(50)).border(2.dp, Ink, RoundedCornerShape(50)))
        }
        // The game
        val shape = RoundedCornerShape(14.dp)
        Surface(
            onClick = onClick,
            modifier = modifier.weight(1f).height(80.dp).onFocusChanged { if (it.isFocused) onFocus() },
            shape = ClickableSurfaceDefaults.shape(shape = shape),
            colors = ClickableSurfaceDefaults.colors(containerColor = if (selected) RowHi else RowBg, focusedContainerColor = RowHi),
            border = ClickableSurfaceDefaults.border(
                border = Border(BorderStroke(1.dp, if (g.isLive) LiveRed.copy(alpha = 0.7f) else Color(0xFF1C2E20)), shape = shape),
                focusedBorder = Border(BorderStroke(3.dp, FS.Green), shape = shape),
            ),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1.03f),
        ) {
            Row(Modifier.fillMaxSize()) {
                // Team-color edge: away over home
                Column(Modifier.width(6.dp).fillMaxHeight()) {
                    Box(Modifier.weight(1f).fillMaxWidth().background(teamColor(g.away)))
                    Box(Modifier.weight(1f).fillMaxWidth().background(teamColor(g.home)))
                }
                Column(Modifier.weight(1f).fillMaxHeight().padding(horizontal = 12.dp, vertical = 6.dp), verticalArrangement = Arrangement.SpaceEvenly) {
                    TeamLine(g.away, g, l)
                    TeamLine(g.home, g, l)
                }
                if (fav) Text("★", color = Gold, fontSize = 18.sp, modifier = Modifier.padding(top = 6.dp, end = 10.dp))
            }
        }
    }
}

@Composable
private fun TeamLine(t: Team, g: Game, l: League) {
    val college = l == League.NCAAF || l == League.NCAAB || l == League.NCAAW || l == League.NCAABASE
    val lost = g.isFinal && !t.winner
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) { NetImage(t.logo, Modifier.fillMaxSize()) }
        Spacer(Modifier.width(10.dp))
        Text(if (college) t.location.ifBlank { t.displayName } else t.nickname.ifBlank { t.displayName },
            color = if (lost) FS.TextDim else Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (g.isLive || g.isFinal) Text(t.score ?: "0", color = if (lost) FS.TextDim else if (g.isLive) Led else Color.White,
            fontSize = 20.sp, fontWeight = FontWeight.Black, fontFamily = FontFamily.Monospace)
        else if ((com.forbiddenstreams.tv.data.AppSettings.version >= 0 && com.forbiddenstreams.tv.data.AppSettings.showOdds)) g.odds?.let { o ->
            val home = t === g.home
            val sp = if (home) o.homeSpread else o.awaySpread
            val fav = o.homeFav == home
            if (sp != null) Text(sp, color = if (fav) Gold else FS.TextDim, fontSize = 15.sp, fontWeight = FontWeight.Black, fontFamily = FontFamily.Monospace)
        }
    }
}

/** NFL RedZone as the first stop on the NFL timeline. */
@Composable
private fun RedZoneRow() {
    val context = LocalContext.current
    Row(Modifier.fillMaxWidth().height(70.dp), verticalAlignment = Alignment.CenterVertically) {
        Spacer(Modifier.width(108.dp))
        val shape = RoundedCornerShape(14.dp)
        Surface(
            onClick = {
                fun norm(x: String) = x.lowercase().replace(Regex("[^a-z0-9]+"), " ").trim()
                val all = Session.liveAll.orEmpty()
                val ch = all.firstOrNull { norm(it.name) == "nfl redzone sunday" }
                    ?: all.filter { norm(it.name).contains("nfl redzone sunday") }.minByOrNull { it.name.length }
                if (ch != null) playChannels(context, listOf(ch), 0)
                else toast(context, "\"NFL REDZONE SUNDAY\" isn't in your playlist")
            },
            modifier = Modifier.weight(1f).height(58.dp),
            shape = ClickableSurfaceDefaults.shape(shape = shape),
            colors = ClickableSurfaceDefaults.colors(containerColor = Color(0xFF8E0E0E), contentColor = Color.White,
                focusedContainerColor = Color(0xFFD62828), focusedContentColor = Color.White),
            border = ClickableSurfaceDefaults.border(border = Border(BorderStroke(1.dp, Color(0x66FFFFFF)), shape = shape),
                focusedBorder = Border(BorderStroke(3.dp, FS.Green), shape = shape)),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1.03f),
        ) {
            Row(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) { NetImage("https://a.espncdn.com/i/teamlogos/leagues/500/nfl.png", Modifier.fillMaxSize()) }
                Spacer(Modifier.width(12.dp))
                Text("RedZone", fontSize = 22.sp, fontWeight = FontWeight.Black, letterSpacing = 1.sp)
                Spacer(Modifier.weight(1f))
                Text("every touchdown", fontSize = 13.sp, modifier = Modifier.alpha(0.8f))
            }
        }
    }
}

private val jumboShape = RoundedCornerShape(26.dp)

/** The jumbotron frame: team-color diagonal split, scan lines, a lime rim. */
@Composable
private fun JumboFrame(left: Color, right: Color, content: @Composable () -> Unit) {
    Box(
        Modifier.fillMaxSize().clip(jumboShape).background(Ink)
            .drawBehind {
                val w = size.width; val h = size.height
                val cut = w * 0.5f; val lean = w * 0.09f
                val lp = Path().apply { moveTo(0f, 0f); lineTo(cut + lean, 0f); lineTo(cut - lean, h); lineTo(0f, h); close() }
                val rp = Path().apply { moveTo(cut + lean, 0f); lineTo(w, 0f); lineTo(w, h); lineTo(cut - lean, h); close() }
                drawPath(lp, Brush.linearGradient(listOf(left.copy(alpha = 0.85f), left.copy(alpha = 0.25f), Ink), Offset(0f, 0f), Offset(cut * 1.1f, h)))
                drawPath(rp, Brush.linearGradient(listOf(Ink, right.copy(alpha = 0.25f), right.copy(alpha = 0.85f)), Offset(cut * 0.9f, 0f), Offset(w, h)))
                // The seam between the teams.
                drawLine(Color.White.copy(alpha = 0.35f), Offset(cut + lean, 0f), Offset(cut - lean, h), strokeWidth = 3f)
                // Darken the bottom for the info strip.
                drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color(0xE6000000)), startY = h * 0.55f, endY = h))
                // LED scan lines.
                val step = 4.dp.toPx()
                var y = 0f
                while (y < h) { drawLine(Color.Black.copy(alpha = 0.22f), Offset(0f, y), Offset(w, y), strokeWidth = 1.2f); y += step }
            }
            .border(2.dp, Brush.linearGradient(listOf(Led, FS.GreenDeep, Led)), jumboShape),
    ) { content() }
}

@Composable
private fun Jumbotron(l: League, g: Game, fav: Boolean) {
    val mono = remember { FontFamily(Font(R.font.share_tech_mono)) }
    val pulse = rememberInfiniteTransition(label = "j").animateFloat(0.4f, 1f, infiniteRepeatable(tween(800), RepeatMode.Reverse), label = "a")
    JumboFrame(teamColor(g.away), teamColor(g.home)) {
        Column(Modifier.fillMaxSize().padding(horizontal = 30.dp, vertical = 22.dp)) {
            // Top bar
            Row(verticalAlignment = Alignment.CenterVertically) {
                LeagueLogo(l.logoUrl, l.icon, Modifier.size(26.dp)); Spacer(Modifier.width(10.dp))
                Text(railName(l).uppercase(), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Black, letterSpacing = 3.sp)
                Spacer(Modifier.weight(1f))
                if (fav) { Text("★ YOUR TEAM", color = Gold, fontSize = 14.sp, fontWeight = FontWeight.Black, letterSpacing = 1.sp); Spacer(Modifier.width(14.dp)) }
                when {
                    g.isLive -> Row(Modifier.background(LiveRed, RoundedCornerShape(50)).padding(horizontal = 14.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(9.dp).alpha(pulse.value).background(Color.White, RoundedCornerShape(50)))
                        Spacer(Modifier.width(8.dp))
                        Text("LIVE", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Black, letterSpacing = 2.sp)
                    }
                    g.isFinal -> Text("FINAL", color = Color.Black, fontSize = 14.sp, fontWeight = FontWeight.Black, letterSpacing = 2.sp,
                        modifier = Modifier.background(Color(0xFFCFE8C6), RoundedCornerShape(50)).padding(horizontal = 14.dp, vertical = 5.dp))
                    else -> Text(Fmt.day(g.start), color = Color.Black, fontSize = 14.sp, fontWeight = FontWeight.Black, letterSpacing = 2.sp,
                        modifier = Modifier.background(Led, RoundedCornerShape(50)).padding(horizontal = 14.dp, vertical = 5.dp))
                }
            }
            // Teams and the score
            Row(Modifier.weight(1f).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                JumboTeam(g.away, "AWAY", g, l, Modifier.weight(1f))
                Column(Modifier.widthIn(min = 200.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    val glow = TextStyle(fontFamily = mono, shadow = Shadow(Led.copy(alpha = 0.9f), Offset.Zero, 28f))
                    if (g.isLive || g.isFinal) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(g.away.score ?: "0", color = if (g.isFinal && !g.away.winner) Color(0xFF8FA58A) else Led, fontSize = 72.sp, style = glow)
                            Text(" : ", color = Color.White.copy(alpha = 0.5f), fontSize = 54.sp, fontFamily = mono)
                            Text(g.home.score ?: "0", color = if (g.isFinal && !g.home.winner) Color(0xFF8FA58A) else Led, fontSize = 72.sp, style = glow)
                        }
                        Text(if (g.isLive) g.detail.uppercase(Locale.US) else "FINAL", color = if (g.isLive) Color(0xFFFF8A80) else Color.White,
                            fontSize = 18.sp, fontWeight = FontWeight.Bold, fontFamily = mono, letterSpacing = 2.sp, maxLines = 1)
                    } else {
                        val t = Fmt.time(g.start)
                        Text(t, color = Led, fontSize = 48.sp, style = glow, maxLines = 1, softWrap = false)
                        val mins = ((g.start - System.currentTimeMillis()) / 60_000L)
                        Text(when {
                            mins in 1..59 -> "STARTS IN $mins MIN"
                            mins in 60..(24 * 60) -> "STARTS IN ${mins / 60}H ${mins % 60}M"
                            mins <= 0 -> "STARTING"
                            else -> Fmt.longDay(g.start).uppercase(Locale.US)
                        }, color = Color.White, fontSize = 16.sp, fontFamily = mono, letterSpacing = 2.sp)
                    }
                }
                JumboTeam(g.home, "HOME", g, l, Modifier.weight(1f))
            }
            if ((com.forbiddenstreams.tv.data.AppSettings.version >= 0 && com.forbiddenstreams.tv.data.AppSettings.showOdds)) {
                // Dec 1: live games keep their lines — the in-game line, refreshed every 30 s.
                val liveO by produceState(if (g.isLive) com.forbiddenstreams.tv.sports.OddsMemory.live[g.id] else null, g.id, g.isLive) {
                    if (!g.isLive) return@produceState
                    while (true) {
                        val o = try { Espn.liveOdds(l, g) } catch (e: Exception) { null }
                        if (o != null) value = o
                        delay(30_000)
                    }
                }
                (liveO ?: g.odds)?.let { o -> OddsBoard(g, o) }
            }
            // Info strip: networks, venue, and what OK does
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    if (g.networks.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        g.networks.take(4).forEach { n ->
                            Text(n, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                                modifier = Modifier.border(1.dp, Color.White.copy(alpha = 0.45f), RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 3.dp))
                        }
                    }
                    g.venue?.let { Text("📍 $it", color = Color.White.copy(alpha = 0.75f), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 6.dp)) }
                }
                Spacer(Modifier.width(14.dp))
                val (txt, bg) = when {
                    g.isLive -> "OK  ▶  WATCH LIVE" to LiveRed
                    g.isFinal && highlightsOffered(g) -> "OK  ▶  HIGHLIGHTS" to FS.Green
                    g.isFinal -> "NO HIGHLIGHTS" to Color(0xFF3A4A3D)
                    else -> "OK  ▶  STREAMS" to FS.Green
                }
                Text(txt, color = if (bg == LiveRed) Color.White else Color.Black, fontSize = 16.sp, fontWeight = FontWeight.Black, letterSpacing = 1.sp,
                    modifier = Modifier.background(bg, RoundedCornerShape(50)).padding(horizontal = 18.dp, vertical = 9.dp))
            }
        }
    }
}

@Composable
private fun JumboTeam(t: Team, side: String, g: Game, l: League, modifier: Modifier) {
    val college = l == League.NCAAF || l == League.NCAAB || l == League.NCAAW || l == League.NCAABASE
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(124.dp), contentAlignment = Alignment.Center) {
            // A soft halo behind the logo.
            Box(Modifier.size(124.dp).background(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.18f), Color.Transparent)), RoundedCornerShape(50)))
            NetImage(t.logo, Modifier.size(106.dp))
        }
        Spacer(Modifier.height(6.dp))
        Text(side, color = Color.White.copy(alpha = 0.6f), fontSize = 11.sp, fontWeight = FontWeight.Black, letterSpacing = 3.sp)
        Text(if (college) t.displayName else t.location.ifBlank { t.displayName }, color = Color.White.copy(alpha = 0.85f), fontSize = 15.sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        Text((if (college) t.nickname else t.nickname.ifBlank { t.abbreviation }).uppercase(Locale.US),
            color = if (g.isFinal && t.winner) Gold else Color.White, fontSize = 24.sp, fontWeight = FontWeight.Black,
            maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, letterSpacing = 1.sp,
            modifier = Modifier.offset(y = (-2).dp))
    }
}

@Composable
private fun JumboEmpty(l: League, loading: Boolean) {
    val mono = remember { FontFamily(Font(R.font.share_tech_mono)) }
    JumboFrame(FS.GreenDeep, FS.GreenDeep) {
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            LeagueLogo(l.logoUrl, l.icon, Modifier.size(110.dp))
            Spacer(Modifier.height(10.dp))
            Text(if (loading) "WARMING UP" else "NO GAMES", color = Led, fontSize = 44.sp, fontFamily = mono,
                style = TextStyle(shadow = Shadow(Led.copy(alpha = 0.9f), Offset.Zero, 26f)))
            Text(if (loading) "Getting the ${l.label} scoreboard" else "Pick another day or another sport", color = Color.White.copy(alpha = 0.7f), fontSize = 16.sp)
        }
    }
}


/**
 * Dec 1 ("make it more organized"): the betting lines as a sportsbook table — one row per team
 * (logo + name), columns SPREAD · TOTAL · MONEYLINE, numbers lined up, nothing wraps.
 */
@Composable
private fun OddsBoard(g: Game, o: com.forbiddenstreams.tv.sports.Odds) {
    val mono = remember { FontFamily(Font(R.font.share_tech_mono)) }
    val dim = Color.White.copy(alpha = 0.55f)
    val colW = 120.dp
    Column(
        Modifier.fillMaxWidth().padding(bottom = 12.dp).background(Color(0xD9000000), RoundedCornerShape(14.dp))
            .border(1.dp, Gold.copy(alpha = 0.5f), RoundedCornerShape(14.dp)).padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        // Header row
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                if (o.live) {
                    val pulse = rememberInfiniteTransition(label = "o").animateFloat(0.3f, 1f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "a")
                    Box(Modifier.size(8.dp).alpha(pulse.value).background(LiveRed, RoundedCornerShape(50)))
                    Spacer(Modifier.width(6.dp))
                    Text("LIVE LINES", color = LiveRed, fontSize = 12.sp, fontWeight = FontWeight.Black, letterSpacing = 2.sp, maxLines = 1)
                } else Text(if (o.pregame || g.isLive) "PRE-GAME LINES" else "LINES", color = Gold, fontSize = 12.sp,
                    fontWeight = FontWeight.Black, letterSpacing = 2.sp, maxLines = 1)
                Text("  ·  ${o.provider}", color = dim, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            listOf("SPREAD", "TOTAL", "MONEYLINE").forEach {
                Text(it, color = dim, fontSize = 11.sp, fontWeight = FontWeight.Black, letterSpacing = 2.sp, maxLines = 1,
                    textAlign = TextAlign.Center, modifier = Modifier.width(colW))
            }
        }
        Box(Modifier.fillMaxWidth().padding(vertical = 4.dp).height(1.dp).background(Color.White.copy(alpha = 0.12f)))
        @Composable
        fun line(t: Team, spread: String?, total: String?, ml: String?, fav: Boolean) {
            Row(Modifier.fillMaxWidth().height(32.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) { NetImage(t.logo, Modifier.fillMaxSize()) }
                Spacer(Modifier.width(10.dp))
                Text(t.nickname.ifBlank { t.abbreviation }.uppercase(Locale.US), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Black,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (fav) Text("FAV", color = Color.Black, fontSize = 10.sp, fontWeight = FontWeight.Black,
                    modifier = Modifier.padding(end = 8.dp).background(Gold, RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 1.dp))
                listOf(spread, total, ml).forEach { v ->
                    Text(v ?: "—", color = if (v == null) dim else if (fav && v !== total) Gold else Color.White, fontSize = 19.sp, fontFamily = mono,
                        maxLines = 1, softWrap = false, textAlign = TextAlign.Center, modifier = Modifier.width(colW))
                }
            }
        }
        line(g.away, o.awaySpread, o.total?.let { "O $it" }, o.awayML, o.homeFav == false)
        line(g.home, o.homeSpread, o.total?.let { "U $it" }, o.homeML, o.homeFav == true)
    }
}


/**
 * Dec 5: Home's top banner when a live game card is highlighted — the game in the teams' colors,
 * big logos, the LED score and clock, and the line when betting odds are on.
 */
@Composable
fun HomeGameHero(l: League, g: Game, modifier: Modifier) {
    val mono = remember { FontFamily(Font(R.font.share_tech_mono)) }
    val pulse = rememberInfiniteTransition(label = "h").animateFloat(0.4f, 1f, infiniteRepeatable(tween(800), RepeatMode.Reverse), label = "a")
    val glow = TextStyle(fontFamily = mono, shadow = Shadow(Led.copy(alpha = 0.9f), Offset.Zero, 26f))
    val college = l == League.NCAAF || l == League.NCAAB || l == League.NCAAW || l == League.NCAABASE
    Box(modifier.padding(start = 36.dp, end = 36.dp, top = 18.dp, bottom = 8.dp)) {
        JumboFrame(teamColor(g.away), teamColor(g.home)) {
            Column(Modifier.fillMaxSize().padding(horizontal = 26.dp, vertical = 16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LeagueLogo(l.logoUrl, l.icon, Modifier.size(24.dp)); Spacer(Modifier.width(10.dp))
                    Text(railName(l).uppercase(), color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Black, letterSpacing = 3.sp)
                    Spacer(Modifier.weight(1f))
                    if (g.isLive) Row(Modifier.background(LiveRed, RoundedCornerShape(50)).padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(8.dp).alpha(pulse.value).background(Color.White, RoundedCornerShape(50)))
                        Spacer(Modifier.width(7.dp))
                        Text("LIVE", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Black, letterSpacing = 2.sp)
                    }
                }
                Row(Modifier.weight(1f).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    listOf(g.away to "AWAY", g.home to "HOME").forEachIndexed { i, (t, side) ->
                        if (i == 1) {
                            Column(Modifier.widthIn(min = 220.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(g.away.score ?: "0", color = Led, fontSize = 64.sp, style = glow)
                                    Text(" : ", color = Color.White.copy(alpha = 0.5f), fontSize = 44.sp, fontFamily = mono)
                                    Text(g.home.score ?: "0", color = Led, fontSize = 64.sp, style = glow)
                                }
                                Text(g.detail.uppercase(Locale.US), color = Color(0xFFFF8A80), fontSize = 17.sp, fontFamily = mono, letterSpacing = 2.sp, maxLines = 1)
                                if ((com.forbiddenstreams.tv.data.AppSettings.version >= 0 && com.forbiddenstreams.tv.data.AppSettings.showOdds)) g.odds?.let { o ->
                                    val fav = when (o.homeFav) { true -> g.home.abbreviation + " " + (o.homeSpread ?: ""); false -> g.away.abbreviation + " " + (o.awaySpread ?: ""); null -> null }
                                    val txt = listOfNotNull(fav?.trim()?.takeIf { it.isNotBlank() }, o.total?.let { "O/U $it" }).joinToString("  ·  ")
                                    if (txt.isNotBlank()) Text(txt, color = Gold, fontSize = 13.sp, fontFamily = mono, maxLines = 1, modifier = Modifier.padding(top = 4.dp))
                                }
                            }
                        }
                        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = if (i == 0) Arrangement.Start else Arrangement.End) {
                            val logo = @Composable {
                                Box(Modifier.size(110.dp), contentAlignment = Alignment.Center) {
                                    Box(Modifier.size(110.dp).background(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.18f), Color.Transparent)), RoundedCornerShape(50)))
                                    NetImage(t.logo, Modifier.size(92.dp))
                                }
                            }
                            val name = @Composable {
                                Column(Modifier.padding(horizontal = 14.dp), horizontalAlignment = if (i == 0) Alignment.Start else Alignment.End) {
                                    Text(side, color = Color.White.copy(alpha = 0.6f), fontSize = 11.sp, fontWeight = FontWeight.Black, letterSpacing = 3.sp)
                                    Text(if (college) t.displayName else t.location.ifBlank { t.displayName }, color = Color.White.copy(alpha = 0.85f), fontSize = 14.sp, maxLines = 1)
                                    Text((if (college) t.nickname else t.nickname.ifBlank { t.abbreviation }).uppercase(Locale.US), color = Color.White,
                                        fontSize = 24.sp, fontWeight = FontWeight.Black, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            if (i == 0) { logo(); name() } else { name(); logo() }
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(g.networks.take(3).joinToString("  ·  "), color = Color.White.copy(alpha = 0.75f), fontSize = 13.sp, maxLines = 1, modifier = Modifier.weight(1f))
                    Text("OK  ▶  CHANNELS", color = Color.Black, fontSize = 13.sp, fontWeight = FontWeight.Black, letterSpacing = 1.sp,
                        modifier = Modifier.background(FS.Green, RoundedCornerShape(50)).padding(horizontal = 14.dp, vertical = 6.dp))
                }
            }
        }
    }
}
