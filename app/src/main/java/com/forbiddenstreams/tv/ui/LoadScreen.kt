package com.forbiddenstreams.tv.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.forbiddenstreams.tv.R
import com.forbiddenstreams.tv.data.Session
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay

/** True while the opening loading screen is up (AppShell waits with its focus until it's gone). */
object LoadScreen {
    var showing by mutableStateOf(true)
    var step by mutableStateOf("Starting…")
    var progress by mutableStateOf(0f)
    /** The intro video (res/raw/intro.mp4) has finished (or couldn't play). */
    var videoDone by mutableStateOf(false)
}

/**
 * Nov 16: a loading screen when the app is opened — the logo, the name and a green bar — while the app
 * gets ready behind it (saved channel list, playlist refresh, Home). It fades out once the channels are
 * there (at least 1.2 s, at most 6 s), so the first screen you see is ready to use.
 */
@Composable
fun LoadScreenHost() {
    val context = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(Unit) {
        val t0 = System.currentTimeMillis()
        // Nov 28 ("just the IPTV playlist; make loading faster"): the loading screen waits for your live
        // channel list, then up to 6 s for today's sports channels. No highlights, games, guides, pictures, movies or TV series are loaded here — those
        // load when you open them. With a saved channel list it opens after at most 15 s and keeps updating
        // in the background.
        LoadScreen.step = "Updating your playlist…"; LoadScreen.progress = 0.08f
        val creep = launch { while (LoadScreen.progress < 0.9f) { delay(250); LoadScreen.progress += (0.92f - LoadScreen.progress) * 0.06f } }
        kotlinx.coroutines.withTimeoutOrNull(60_000) {
            while (Session.source == null) delay(50)
            Session.refreshInBackground(context)
            // The saved channel list is read from the box at the same time; give it a moment.
            kotlinx.coroutines.withTimeoutOrNull(1_500) { while (Session.liveAll == null) delay(50) }
            val hadSaved = Session.liveAll != null
            kotlinx.coroutines.withTimeoutOrNull(if (hadSaved) 15_000L else 60_000L) { Session.awaitRefresh() }
            while (Session.liveAll == null && Session.liveError == null) delay(100)
            // Nov 28: the sports channels for today's games (live first, then the next ones) — found now so
            // the game pop-ups open straight away. Kept quick: the screen waits at most 6 s for this; anything
            // not finished keeps going in the background after Home opens.
            LoadScreen.step = "Getting the sports channels…"
            val sportsJob = SportsPreload.scope.launch {
                val now = System.currentTimeMillis()
                val games = kotlinx.coroutines.coroutineScope {
                    com.forbiddenstreams.tv.sports.SPORTS_ORDER.map { l ->
                        async { (try { com.forbiddenstreams.tv.sports.Espn.week(l, 0, 0) } catch (e: Exception) { emptyMap() }).values.flatten().map { l to it } }
                    }.awaitAll().flatten()
                }.filter { (_, g) -> g.isLive || (!g.isFinal && g.start - now < 6 * 3_600_000L) }
                    .sortedWith(compareBy({ if (com.forbiddenstreams.tv.sports.FavTeams.inGame(context, it.first, it.second)) 0 else 1 },
                        { if (it.second.isLive) 0 else 1 }, { it.second.start }))
                    .take(40)
                val gate = kotlinx.coroutines.sync.Semaphore(6)
                kotlinx.coroutines.coroutineScope {
                    games.map { (l, g) -> async { gate.acquire(); try { GameChannelCache.prepare(l, g) } catch (e: Exception) { } finally { gate.release() } } }.awaitAll()
                }
            }
            if (Session.liveAll != null) kotlinx.coroutines.withTimeoutOrNull(6_000) { sportsJob.join() }
            creep.cancel()
            LoadScreen.progress = 1f
            LoadScreen.step = "Ready"
        }
        creep.cancel()
        // Never shorter than 1.2 s so it doesn't just flash — and the intro video plays to its end first.
        val e = System.currentTimeMillis() - t0
        if (e < 1_200) delay(1_200 - e)
        LoadScreen.showing = false
    }
    AnimatedVisibility(visible = LoadScreen.showing, exit = fadeOut(tween(400))) {
        RetroLoading()
    }
}

/**
 * Nov 17 (user's photo, "exactly like this"): the user's own old-TV picture is the background
 * (`drawable-nodpi/crt_screen.jpg` — his photo with the text and bar painted out), and on it, placed where
 * they are in the photo: "Forbidden Streams TV", "LOADING" with its dots coming in one by one, the chunky
 * segmented bar in a glowing outline that fills as the app loads, and "Plugging In The Revolution".
 * Positions/sizes are fractions of the screen measured from the photo (2576 × 1438).
 */
@Composable
private fun RetroLoading() {
    val lime = Color(0xFFA8EC4C)
    // Nov 17: Share Tech Mono (Google Fonts, OFL) — the closest open font to the photo's terminal lettering.
    val mono = androidx.compose.ui.text.font.FontFamily(androidx.compose.ui.text.font.Font(R.font.share_tech_mono))
    val glow = androidx.compose.ui.text.TextStyle(shadow = androidx.compose.ui.graphics.Shadow(lime.copy(alpha = 0.8f), blurRadius = 22f))
    var dots by androidx.compose.runtime.remember { mutableStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(450); dots = (dots + 1) % 4 } }
    val flicker = rememberInfiniteTransition(label = "crt").animateFloat(0.92f, 1f, infiniteRepeatable(tween(120), RepeatMode.Reverse), label = "f")
    val shown by androidx.compose.animation.core.animateFloatAsState(LoadScreen.progress, tween(500), label = "p")
    val density = androidx.compose.ui.platform.LocalDensity.current

    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
        val w = maxWidth; val h = maxHeight
        fun sp(fracOfH: Float) = with(density) { (h * fracOfH).toSp() }
        Image(painterResource(R.drawable.crt_screen), null, Modifier.fillMaxSize(),
            contentScale = androidx.compose.ui.layout.ContentScale.FillBounds)
        Box(Modifier.fillMaxSize().alpha(flicker.value)) {
            // (Nov 21: mascot removed at the user's request.)
            // Forbidden Streams TV — above LOADING, same green.
            // Dec 1: twice as big, a bit higher up.
            Text("FORBIDDEN LIVE", color = lime, fontSize = sp(0.13f), fontWeight = FontWeight.Bold, fontFamily = mono,
                letterSpacing = sp(0.006f), style = glow, maxLines = 1, softWrap = false,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = h * 0.30f))
            // LOADING + dots one by one (padded so the word doesn't move).
            Text("LOADING" + ".".repeat(dots) + " ".repeat(3 - dots), color = lime, fontSize = sp(0.062f), fontWeight = FontWeight.Bold,
                fontFamily = mono, style = glow, maxLines = 1,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = h * 0.575f)
                    .then(Modifier.graphicsLayer(scaleY = 1.15f)))
            // Nov 17 ("make the loading bar look the same as the picture"): the bar is cut from the photo
            // itself — its rough glowing outline (crt_bar_frame) and one of its blocks (crt_bar_segment), drawn
            // where they are in the photo (2576 × 1438 px); 28 blocks fill as the app loads.
            val frameImg = androidx.compose.ui.graphics.ImageBitmap.imageResource(R.drawable.crt_bar_frame)
            val segImg = androidx.compose.ui.graphics.ImageBitmap.imageResource(R.drawable.crt_bar_segment)
            androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                val sx = size.width / 2576f; val sy = size.height / 1438f
                fun ri(v: Float) = kotlin.math.round(v).toInt()
                drawImage(frameImg, dstOffset = androidx.compose.ui.unit.IntOffset(ri(600 * sx), ri(932 * sy)),
                    dstSize = androidx.compose.ui.unit.IntSize(ri(1380 * sx), ri(184 * sy)),
                    filterQuality = androidx.compose.ui.graphics.FilterQuality.High)
                val n = 28
                val filled = (shown.coerceIn(0f, 1f) * n).toInt().coerceAtLeast(1)
                for (i in 0 until filled) {
                    val x = 665.5f + i * 44.76f
                    drawImage(segImg, dstOffset = androidx.compose.ui.unit.IntOffset(ri(x * sx), ri(986 * sy)),
                        dstSize = androidx.compose.ui.unit.IntSize(ri(45 * sx), ri(81 * sy)),
                        filterQuality = androidx.compose.ui.graphics.FilterQuality.High)
                }
            }
            Text("Plugging In The Revolution", color = lime, fontSize = sp(0.056f), fontWeight = FontWeight.Normal, fontFamily = mono,
                style = glow, maxLines = 1,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = h * 0.772f))
        }
        // Fine scan lines over everything, like the photo.
        androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
            val step = 3.dp.toPx(); var y = 0f
            while (y < size.height) { drawRect(Color(0x22000000), androidx.compose.ui.geometry.Offset(0f, y), androidx.compose.ui.geometry.Size(size.width, step / 2)); y += step }
        }
    }
}


/** Sports work that may outlive the loading screen (finishes in the background). */
object SportsPreload {
    val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + com.forbiddenstreams.tv.data.Http.backgroundLane)
}


private fun circ(cx: Float, cy: Float, r: Float) = "M${cx - r} $cy a$r $r 0 1 0 ${2 * r} 0 a$r $r 0 1 0 ${-2 * r} 0"
private fun rrect(x: Float, y: Float, w: Float, h: Float, r: Float) =
    "M${x + r} $y H${x + w - r} Q${x + w} $y ${x + w} ${y + r} V${y + h - r} Q${x + w} ${y + h} ${x + w - r} ${y + h} " +
        "H${x + r} Q$x ${y + h} $x ${y + h - r} V${y + r} Q$x $y ${x + r} $y Z"

/**
 * Nov 21: our own mascot — "Spike", a kid with spiky hair and a striped tee (our own design), shaded so he
 * looks rounded, who blinks. 200 × 200 box, lit from the top-left.
 */
private object Spike {
    val head = listOf(
        "M64 88 Q64 128 100 130 Q136 128 136 88",                                                       // face
        "M62 86 Q58 56 80 44 L84 34 L92 41 Q100 36 106 38 L112 28 L118 40 Q128 42 132 46 L142 42 L138 56 Q142 70 138 86", // hair top
        "M62 86 Q68 70 78 72 Q82 62 92 68 Q100 58 108 68 Q118 62 122 72 Q132 70 138 86",                 // fringe
        "M64 92 Q54 92 56 104 Q58 112 66 110 M136 92 Q146 92 144 104 Q142 112 134 110",                 // ears
        "M77 85 Q85 80 93 84", "M107 84 Q115 80 123 85",                                                // brows
        "M100 98 Q104 104 98 106", "M86 113 Q100 124 114 113",                                          // nose, smile
    )
    val body = listOf(
        "M90 128 V144 M110 128 V144",                                                                   // neck
        "M66 150 Q56 160 54 198 M134 150 Q144 160 146 198", "M66 150 Q100 140 134 150", "M84 146 Q100 158 116 146", // shirt
    )
    val stripes = listOf("M58 172 Q100 164 142 172 M56 188 Q100 180 144 188")
    const val SHIRT = "M66 150 Q56 160 54 198 L146 198 Q144 160 134 150 Q100 140 66 150 Z"
    const val NECK = "M90 126 L90 146 Q100 152 110 146 L110 126 Z"
    const val FACE = "M64 88 Q64 128 100 130 Q136 128 136 88 Q136 50 100 50 Q64 50 64 88 Z"
    const val EARS = "M64 92 Q54 92 56 104 Q58 112 66 110 Z M136 92 Q146 92 144 104 Q142 112 134 110 Z"
    const val HAIR = "M62 86 Q58 56 80 44 L84 34 L92 41 Q100 36 106 38 L112 28 L118 40 Q128 42 132 46 L142 42 L138 56 Q142 70 138 86 Q132 70 122 72 Q118 62 108 68 Q100 58 92 68 Q82 62 78 72 Q68 70 62 86 Z"
    const val SHADE = "M122 128 Q134 116 136 96 Q140 124 106 130 Z"
    const val CLOSED = "M79 96 Q85 100 91 96 M109 96 Q115 100 121 96"
    val eyes = listOf(circ(85f, 95f, 5f), circ(115f, 95f, 5f))
}

/** Spike, glowing: pops in, bobs, tilts his head a little and blinks (sometimes twice). */
@Composable
private fun TvGuy(color: Color, modifier: Modifier) {
    fun parse(d: String) = androidx.compose.ui.graphics.vector.PathParser().parsePathString(d).toPath()
    val P = androidx.compose.runtime.remember {
        object {
            val head = Spike.head.map { parse(it) }; val body = Spike.body.map { parse(it) }; val stripes = Spike.stripes.map { parse(it) }
            val shirt = parse(Spike.SHIRT); val neck = parse(Spike.NECK); val face = parse(Spike.FACE); val ears = parse(Spike.EARS)
            val hair = parse(Spike.HAIR); val shade = parse(Spike.SHADE); val closed = parse(Spike.CLOSED)
            val eyes = Spike.eyes.map { parse(it) }
        }
    }
    val enter = androidx.compose.runtime.remember { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(Unit) { enter.animateTo(1f, androidx.compose.animation.core.spring(dampingRatio = 0.55f, stiffness = 160f)) }
    var blinking by androidx.compose.runtime.remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        var n = 0
        while (true) {
            delay(2_600)
            blinking = true; delay(150); blinking = false
            if (++n % 3 == 0) { delay(170); blinking = true; delay(140); blinking = false } // a double blink now and then
        }
    }
    val inf = rememberInfiniteTransition(label = "spike")
    val bob = inf.animateFloat(0f, 1f, infiniteRepeatable(tween(1_400), RepeatMode.Reverse), label = "b")
    val tilt = inf.animateFloat(-1f, 1f, infiniteRepeatable(tween(2_600), RepeatMode.Reverse), label = "t")
    androidx.compose.foundation.Canvas(modifier.alpha(enter.value.coerceIn(0f, 1f))) {
        val k = size.minDimension / 200f
        translate(top = (bob.value - 0.5f) * 3f * k + (1f - enter.value) * 60f * k) {
            scale(k, pivot = androidx.compose.ui.geometry.Offset.Zero) {
                fun stroke(w: Float) = androidx.compose.ui.graphics.drawscope.Stroke(w, cap = androidx.compose.ui.graphics.StrokeCap.Round,
                    join = androidx.compose.ui.graphics.StrokeJoin.Round)
                fun glow(paths: List<androidx.compose.ui.graphics.Path>, w0: Float = 2.8f) {
                    for ((w, a) in listOf(w0 + 8f to 0.10f, w0 + 4f to 0.22f, w0 to 1f)) paths.forEach { drawPath(it, color.copy(alpha = a), style = stroke(w)) }
                }
                fun rg(cx: Float, cy: Float, r: Float, vararg stops: Pair<Float, Color>) =
                    androidx.compose.ui.graphics.Brush.radialGradient(*stops, center = androidx.compose.ui.geometry.Offset(cx, cy), radius = r)
                val skin = rg(88f, 80f, 56f, 0f to Color(0xCCC8FF7A), 0.6f to Color(0x806FBF2E), 1f to Color(0xE6173A0C))
                // Body.
                drawPath(P.shirt, rg(80f, 150f, 90f, 0f to Color(0xA68FD640), 1f to Color(0xE60C1E07)))
                drawPath(P.neck, skin)
                glow(P.body); glow(P.stripes, 2.2f)
                // Head, with a slight tilt.
                rotate(tilt.value * 2.5f, pivot = androidx.compose.ui.geometry.Offset(100f, 138f)) {
                    drawPath(P.face, skin); drawPath(P.ears, skin)
                    drawPath(P.hair, rg(92f, 48f, 60f, 0f to Color(0xE67FC23A), 1f to Color(0xF20C1E07)))
                    for (cx in listOf(80f, 120f)) drawCircle(rg(cx, 108f, 9f, 0f to Color(0x73C8FF7A), 1f to Color(0x00C8FF7A)), 9f, androidx.compose.ui.geometry.Offset(cx, 108f))
                    drawPath(P.shade, Color(0x7306110A))
                    glow(P.head)
                    if (blinking) glow(listOf(P.closed), 2.8f)
                    else {
                        P.eyes.forEach { drawPath(it, color) }
                        for (cx in listOf(86.6f, 116.6f)) drawCircle(Color(0xFF06110A), 1.7f, androidx.compose.ui.geometry.Offset(cx, 93.4f))
                    }
                }
            }
        }
    }
}
