package com.forbiddenstreams.tv.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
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
import com.forbiddenstreams.tv.data.LiveChannel
import com.forbiddenstreams.tv.data.Session
import com.forbiddenstreams.tv.sports.Fight
import com.forbiddenstreams.tv.sports.FightOdds
import com.forbiddenstreams.tv.sports.Fighter
import com.forbiddenstreams.tv.sports.League
import com.forbiddenstreams.tv.sports.Ufc
import com.forbiddenstreams.tv.sports.UfcEvent
import com.forbiddenstreams.tv.sports.logoUrl
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Locale

private val URed = Color(0xFFE53935)
private val UBlue = Color(0xFF2F6BFF)
private val UGold = Color(0xFFFFC83D)
private val ULime = Color(0xFF9CFF5A)
private val UPanel = Color(0xE6070D08)

/**
 * Dec 5: UFC on the Sports tab — the events on the left; on the right the highlighted event's fight card
 * (Main Card, Prelims…) with each fighter's picture, record, country and the fight's moneyline odds.
 * OK on an event or a fight = the playlist's channels for that event.
 */
@Composable
fun UfcTab(firstReq: FocusRequester, onUp: () -> Unit) {
    val events by produceState(Ufc.cached) {
        while (true) {
            val e = try { Ufc.events() } catch (x: Exception) { null }
            if (e != null) value = e
            delay(if (e == null) 8_000 else 60_000)
        }
    }
    var focusedId by remember { mutableStateOf<String?>(null) }
    var pick by remember { mutableStateOf<UfcEvent?>(null) }
    val list = events
    val now = System.currentTimeMillis()
    // Live first, then upcoming (soonest first), then the past week's (newest first).
    val ordered = remember(list) {
        list.orEmpty().sortedWith(compareBy({ if (it.isLive) 0 else if (!it.isFinal) 1 else 2 }, { if (it.isFinal) -it.start else it.start }))
    }
    val shown = ordered.firstOrNull { it.id == focusedId } ?: ordered.firstOrNull()

    Row(Modifier.fillMaxSize().padding(start = 22.dp, end = 26.dp, top = 10.dp, bottom = 18.dp)) {
        Column(Modifier.weight(0.36f).fillMaxHeight()) {
            Row(Modifier.padding(start = 6.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                NetImage(League.UFC.logoUrl, Modifier.size(34.dp))
                Spacer(Modifier.width(10.dp))
                Text("EVENTS", color = ULime, fontSize = 15.sp, fontWeight = FontWeight.Black, letterSpacing = 3.sp)
                Spacer(Modifier.weight(1f))
                Text("${ordered.count { !it.isFinal }} upcoming", color = FS.TextDim, fontSize = 13.sp)
            }
            when {
                list == null -> LoadingBox("Loading UFC")
                ordered.isEmpty() -> MessageBox("No UFC events", "Nothing on the schedule for the next 6 weeks.")
                else -> LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(top = 4.dp, bottom = 30.dp, end = 4.dp)) {
                    items(ordered.size, key = { ordered[it].id }) { i ->
                        val e = ordered[i]
                        EventCard(e, selected = shown?.id == e.id,
                            modifier = Modifier.then(if (i == 0) Modifier.focusRequester(firstReq) else Modifier)
                                .onPreviewKeyEvent { ev ->
                                    if (i == 0 && ev.nativeKeyEvent.action == android.view.KeyEvent.ACTION_DOWN &&
                                        ev.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_DPAD_UP) { onUp(); true } else false
                                },
                            onFocus = { focusedId = e.id }, onClick = { pick = e })
                    }
                }
            }
        }
        Spacer(Modifier.width(20.dp))
        Box(Modifier.weight(0.64f).fillMaxHeight()) {
            if (shown != null) FightCard(shown, onWatch = { pick = shown })
        }
    }
    pick?.let { UfcChannelsDialog(it, onClose = { pick = null }) }
}

private fun whenText(e: UfcEvent): String {
    val now = System.currentTimeMillis()
    val d = SimpleDateFormat("EEE MMM d", Locale.US).format(e.start).uppercase(Locale.US)
    return when {
        e.isLive -> "LIVE NOW"
        e.isFinal -> "$d · FINAL"
        e.start - now in 0..(24 * 3_600_000L) -> "TODAY · ${Fmt.time(e.start)}"
        else -> "$d · ${Fmt.time(e.start)}"
    }
}

@Composable
private fun EventCard(e: UfcEvent, selected: Boolean, modifier: Modifier, onFocus: () -> Unit, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    val main = e.main
    Surface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().height(112.dp).onFocusChanged { if (it.isFocused) onFocus() },
        shape = ClickableSurfaceDefaults.shape(shape = shape),
        colors = ClickableSurfaceDefaults.colors(containerColor = if (selected) Color(0xFF16261A) else UPanel, focusedContainerColor = Color(0xFF16261A)),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(1.dp, if (e.isLive) URed else Color(0xFF1C2E20)), shape = shape),
            focusedBorder = Border(BorderStroke(3.dp, FS.Green), shape = shape),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.03f),
    ) {
        Row(Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            // The main event's two fighters, faces overlapping.
            if (main != null) Box(Modifier.width(96.dp).height(80.dp)) {
                Headshot(main.red, URed, Modifier.size(62.dp).align(Alignment.TopStart))
                Headshot(main.blue, UBlue, Modifier.size(62.dp).align(Alignment.BottomEnd))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(e.name, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Black, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(4.dp))
                Text(whenText(e), color = if (e.isLive) URed else if (e.isFinal) FS.TextDim else ULime, fontSize = 13.sp, fontWeight = FontWeight.Black, letterSpacing = 1.sp)
                if (e.networks.isNotEmpty()) Text(e.networks.joinToString(" · "), color = FS.TextDim, fontSize = 12.sp, maxLines = 1)
            }
        }
    }
}

/** A fighter's picture in a colored ring (red corner / blue corner). */
@Composable
private fun Headshot(f: Fighter, ring: Color, modifier: Modifier) {
    Box(modifier.clip(RoundedCornerShape(50)).background(Brush.verticalGradient(listOf(ring.copy(alpha = 0.55f), Color(0xFF0A0F0B))))
        .border(2.dp, ring, RoundedCornerShape(50)), contentAlignment = Alignment.BottomCenter) {
        Text(f.name.split(' ').mapNotNull { it.firstOrNull()?.uppercaseChar() }.take(2).joinToString(""), color = Color.White.copy(alpha = 0.5f),
            fontSize = 16.sp, fontWeight = FontWeight.Black, modifier = Modifier.align(Alignment.Center))
        NetImage(f.headshot, Modifier.fillMaxSize(), crop = true)
    }
}

/** The fight card on the right. */
@Composable
private fun FightCard(e: UfcEvent, onWatch: () -> Unit) {
    val mono = remember { FontFamily(Font(R.font.share_tech_mono)) }
    val shape = RoundedCornerShape(24.dp)
    Column(Modifier.fillMaxSize().clip(shape).background(Color(0xF2050906)).border(2.dp, Brush.linearGradient(listOf(URed, ULime, UBlue)), shape)) {
        // Header
        Row(Modifier.fillMaxWidth().background(Brush.horizontalGradient(listOf(URed.copy(alpha = 0.35f), Color.Transparent, UBlue.copy(alpha = 0.35f))))
            .padding(horizontal = 22.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            NetImage(League.UFC.logoUrl, Modifier.size(54.dp))
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(e.name, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Black, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(listOfNotNull(
                    SimpleDateFormat("EEEE, MMM d", Locale.US).format(e.start) + " · " + Fmt.time(e.start),
                    e.venue).joinToString("  ·  "), color = Color.White.copy(alpha = 0.75f), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (e.networks.isNotEmpty()) Text("📺 " + e.networks.joinToString(" · "), color = ULime, fontSize = 13.sp, maxLines = 1)
            }
            Spacer(Modifier.width(10.dp))
            val (txt, bg) = when {
                e.isLive -> "● LIVE" to URed
                e.isFinal -> "FINAL" to Color(0xFF3A4A3D)
                else -> "OK ▶ CHANNELS" to FS.Green
            }
            Text(txt, color = if (bg == FS.Green) Color.Black else Color.White, fontSize = 13.sp, fontWeight = FontWeight.Black, letterSpacing = 1.sp,
                modifier = Modifier.background(bg, RoundedCornerShape(50)).padding(horizontal = 14.dp, vertical = 7.dp))
        }
        val segs = remember(e) { Ufc.card(e) }
        val state = rememberLazyListState()
        LaunchedEffect(e.id) { try { state.scrollToItem(0) } catch (x: Exception) { } }
        LazyColumn(Modifier.fillMaxSize(), state = state, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            segs.forEach { (seg, fights) ->
                item(key = "s_$seg") {
                    Row(Modifier.fillMaxWidth().padding(start = 6.dp, top = 6.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(seg.uppercase(Locale.US), color = UGold, fontSize = 13.sp, fontWeight = FontWeight.Black, letterSpacing = 3.sp)
                        Spacer(Modifier.width(10.dp))
                        Box(Modifier.weight(1f).height(1.dp).background(Brush.horizontalGradient(listOf(UGold.copy(alpha = 0.6f), Color.Transparent))))
                        Text("  ${fights.size} fights", color = FS.TextDim, fontSize = 12.sp)
                    }
                }
                fights.forEach { f -> item(key = f.id) { FightRow(e, f, mono, onWatch) } }
            }
        }
    }
}

@Composable
private fun FightRow(e: UfcEvent, f: Fight, mono: FontFamily, onClick: () -> Unit) {
    val odds by produceState<FightOdds?>(null, f.id) { value = Ufc.odds(e, f) }
    val main = f.note?.contains("Main Event", true) == true
    val shape = RoundedCornerShape(14.dp)
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().height(if (main) 120.dp else 100.dp),
        shape = ClickableSurfaceDefaults.shape(shape = shape),
        colors = ClickableSurfaceDefaults.colors(containerColor = if (main) Color(0xFF14201A) else Color(0xFF0C130E), focusedContainerColor = Color(0xFF1A2E1F)),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(1.dp, if (main) UGold.copy(alpha = 0.6f) else if (f.isLive) URed else Color(0xFF1C2E20)), shape = shape),
            focusedBorder = Border(BorderStroke(2.5.dp, FS.Green), shape = shape),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.02f),
    ) {
        Row(Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Corner(f.red, URed, odds?.redML, odds?.redFav == true, f, left = true, big = main, mono = mono, modifier = Modifier.weight(1f))
            Column(Modifier.width(130.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                if (f.note != null && main) Text("MAIN EVENT", color = UGold, fontSize = 11.sp, fontWeight = FontWeight.Black, letterSpacing = 2.sp)
                else if (f.note?.contains("Co-Main", true) == true) Text("CO-MAIN", color = UGold, fontSize = 11.sp, fontWeight = FontWeight.Black, letterSpacing = 2.sp)
                Text(f.weight.uppercase(Locale.US), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Black, maxLines = 1, textAlign = TextAlign.Center)
                Text("VS", color = Color.White.copy(alpha = 0.35f), fontSize = 18.sp, fontFamily = mono)
                Text(when {
                    f.isLive -> "● LIVE " + f.detail
                    f.isFinal -> f.result ?: "FINAL"
                    else -> (f.rounds?.let { "$it RDS · " } ?: "") + Fmt.time(f.start)
                }, color = if (f.isLive) URed else if (f.isFinal) FS.TextDim else ULime, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                    maxLines = 2, textAlign = TextAlign.Center, overflow = TextOverflow.Ellipsis)
            }
            Corner(f.blue, UBlue, odds?.blueML, odds?.redFav == false, f, left = false, big = main, mono = mono, modifier = Modifier.weight(1f))
        }
    }
}

/** One side of a fight: picture, name, record, flag, and the moneyline (gold = favorite). */
@Composable
private fun Corner(p: Fighter, ring: Color, ml: String?, fav: Boolean, f: Fight, left: Boolean, big: Boolean, mono: FontFamily, modifier: Modifier) {
    // Dec 5: the picture keeps its size and the text takes what's left, so both fighters always show in full.
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        if (left) Headshot(p, ring, Modifier.size(if (big) 92.dp else 76.dp))
        CornerInfo(p, ml, fav, f, left, big, mono, Modifier.weight(1f).padding(horizontal = 12.dp))
        if (!left) Headshot(p, ring, Modifier.size(if (big) 92.dp else 76.dp))
    }
}

@Composable
private fun CornerInfo(p: Fighter, ml: String?, fav: Boolean, f: Fight, left: Boolean, big: Boolean, mono: FontFamily, modifier: Modifier) {
    val lost = f.isFinal && !p.winner
    Column(modifier, horizontalAlignment = if (left) Alignment.Start else Alignment.End) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (!left && f.isFinal && p.winner) WinTag()
            Text(p.name, color = if (lost) FS.TextDim else Color.White, fontSize = if (big) 19.sp else 17.sp, fontWeight = FontWeight.Black,
                maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = if (big) 21.sp else 19.sp,
                textAlign = if (left) TextAlign.Start else TextAlign.End, modifier = Modifier.weight(1f, fill = false))
            if (left && f.isFinal && p.winner) WinTag()
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (left) { p.flag?.let { NetImage(it, Modifier.size(width = 20.dp, height = 14.dp)) }; Spacer(Modifier.width(6.dp)) }
            Text(listOfNotNull(p.record, p.country).filter { it.isNotBlank() }.joinToString(" · "), color = FS.TextDim, fontSize = 12.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            if (!left) { Spacer(Modifier.width(6.dp)); p.flag?.let { NetImage(it, Modifier.size(width = 20.dp, height = 14.dp)) } }
        }
        if (ml != null && com.forbiddenstreams.tv.data.AppSettings.showOdds) Text(ml, color = if (fav) Color.Black else Color.White, fontSize = 15.sp, fontFamily = mono,
            modifier = Modifier.padding(top = 3.dp).background(if (fav) UGold else Color(0x33FFFFFF), RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 1.dp))
    }
}

@Composable
private fun WinTag() {
    Text("W", color = Color.Black, fontSize = 11.sp, fontWeight = FontWeight.Black,
        modifier = Modifier.padding(horizontal = 6.dp).background(ULime, RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 1.dp))
}

/** OK on a UFC event: "Event Hasn't Started" until 1 minute before, then the playlist's channels for it. */
@Composable
fun UfcChannelsDialog(e: UfcEvent, onClose: () -> Unit) {
    val context = LocalContext.current
    val now by produceState(System.currentTimeMillis(), e.id) { while (true) { value = System.currentTimeMillis(); delay(1_000) } }
    if (!e.isLive && !e.isFinal && now < e.start - 60_000L) {
        val left = (e.start - now) / 1000
        val h = left / 3600; val m = (left % 3600) / 60; val s = left % 60
        val inTxt = when { h >= 24 -> "${h / 24}d ${h % 24}h"; h > 0 -> "${h}h ${m}m"; m > 0 -> "${m}m ${s}s"; else -> "${s}s" }
        ChoiceDialog(
            "Event Hasn't Started",
            "${e.name}\nStarts ${SimpleDateFormat("EEE MMM d", Locale.US).format(e.start)} at ${Fmt.time(e.start)} · in $inTxt" +
                (if (e.networks.isNotEmpty()) "\nTV: ${e.networks.joinToString(", ")}" else "") + "\nThe channels show up 1 minute before the start.",
            listOf<Pair<String, () -> Unit>>("OK" to onClose), onDismiss = onClose,
        )
        return
    }
    val chans = remember(e.id, Session.liveAll) { ufcChannels(e) }
    val opts = chans.mapIndexed { i, c ->
        val q = com.forbiddenstreams.tv.player.StreamQuality.label(context, c.id, c.name)
        "\u0001${League.UFC.logoUrl}\u0001\u0001${c.name}" + (q?.let { "   [$it]" } ?: "") to { onClose(); playChannels(context, chans, i) }
    }
    ChoiceDialog(
        e.name,
        if (opts.isEmpty()) "No channel for this event in your playlist" + (if (e.networks.isNotEmpty()) " · TV: ${e.networks.joinToString(", ")}" else "")
        else "Pick a channel to watch" + (if (e.networks.isNotEmpty()) " · TV: ${e.networks.joinToString(", ")}" else ""),
        opts.ifEmpty { listOf<Pair<String, () -> Unit>>("OK" to onClose) }, onDismiss = onClose,
    )
}

/** The playlist's channels for a UFC event: the main event's names, the event number, then other UFC channels. */
private fun ufcChannels(e: UfcEvent): List<LiveChannel> {
    fun norm(s: String) = " " + s.lowercase(Locale.US).replace("+", " plus ").replace(Regex("[^a-z0-9]+"), " ").trim() + " "
    val main = e.main
    val mainNames = listOfNotNull(main?.red?.lastName, main?.blue?.lastName).filter { it.length >= 3 }.map { norm(it) }
    val allNames = e.fights.flatMap { listOf(it.red.lastName, it.blue.lastName) }.filter { it.length >= 4 }.map { norm(it) }.distinct()
    val num = Regex("UFC\\s*(\\d{3})", RegexOption.IGNORE_CASE).find(e.name)?.groupValues?.get(1)
    val nets = e.networks.map { norm(it).trim() }.filter { it.isNotBlank() }
    val cats = Session.liveCats.orEmpty().associate { it.id to norm(it.name) }
    return Session.liveAll.orEmpty().mapNotNull { c ->
        val n = norm(c.name)
        val cat = cats[c.categoryId].orEmpty()
        val ufc = n.contains(" ufc ") || n.contains(" mma ") || cat.contains(" ufc ")
        val both = mainNames.size == 2 && mainNames.all { n.contains(it) }
        val one = mainNames.count { n.contains(it) }
        val numHit = num != null && (n.contains(" $num ") && (n.contains(" ufc ") || cat.contains(" ufc ")))
        val other = allNames.count { n.contains(it) }
        val net = nets.any { n.contains(" $it ") || cat.contains(" $it ") }
        var s = 0
        if (both) s += 100
        if (one > 0 && !both) s += 40
        if (numHit) s += 60
        if (other > 0) s += 10
        if (ufc) s += 15
        if (net && (ufc || one > 0 || other > 0)) s += 10
        if (n.contains(" fight pass ")) s -= 5
        if (s < 25 && !(ufc && (numHit || one > 0))) {
            // A plain 24/7 UFC channel still counts, below the event's own.
            if (ufc && s >= 15) c to s else null
        } else c to s
    }.sortedWith(compareBy({ -it.second }, { it.first.name.length })).take(12).map { it.first }
}
