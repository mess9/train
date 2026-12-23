package train.app

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.delay
import train.core.RestTimer

private val restBody = Brush.verticalGradient(listOf(Color(0xFF14171A), Color(0xFF1C2023)))
private val restFill = Brush.verticalGradient(0f to Color(0xFF647B38), 0.45f to Color(0xFF4B5E2A), 1f to Color(0xFF3B4B21))

/**
 * Отдых внизу экрана: остаток — сплошной заливкой на всю плашку, она убывает влево. Открытый отдых
 * (в плане его нет) — без заливки, сколько прошло.
 */
@Composable
internal fun RestBar(app: AppState, rest: RestTimer, now: Instant) {
    val until = rest.until
    val left = until?.let { it - now }
    val frac = left?.let { (it.inWholeMilliseconds / (rest.total * 1000f)).coerceIn(0f, 1f) } ?: 0f
    // Тик — раз в секунду, а заливка идёт ровно
    val fill by animateFloatAsState(frac, if (reducedMotion()) snap() else tween(1000, easing = LinearEasing))
    Row(
        Modifier.fillMaxWidth().background(restBody).drawBehind { restFill(fill) }.padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Txt(rest.label, ts(13.sp, Color(0xFFD6DCCB)), maxLines = 1)
            Txt(
                if (left == null) mmss(now - rest.since) else if (left.isPositive()) mmss(left + 999.milliseconds) else "пора",
                ts(38.sp, if (left == null || left.isPositive()) C.Text else C.Lime, FontWeight.Bold).copy(lineHeight = 42.sp, fontFeatureSettings = "tnum"),
                maxLines = 1,
            )
        }
        if (left != null) {
            Btn("−15", { app.rest = rest.shift(-15, Clock.System.now()) }, kind = Kind.Chip)
            Btn("+15", { app.rest = rest.shift(15, Clock.System.now()) }, kind = Kind.Chip)
        }
        Btn("Скрыть", { app.rest = null }, kind = Kind.Chip)
    }
}

private fun DrawScope.restFill(share: Float) {
    val px = 1.dp.toPx()
    // Утоплено: тень под верхним краем
    drawRect(Brush.verticalGradient(listOf(Color(0x80000000), Color.Transparent), 0f, 6 * px), size = Size(size.width, 6 * px))
    val w = size.width * share
    if (w < 2 * px) return
    drawRect(restFill, size = Size(w, size.height))
    drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color(0x33000000)), size.height - 14 * px, size.height), Offset(0f, size.height - 14 * px), Size(w, 14 * px))
    drawRect(Color(0x2EFFFFFF), size = Size(w, px))
    drawRect(Color(0xFFA3BD66), Offset(w - 2 * px, 0f), Size(2 * px, size.height))
    drawRect(Brush.horizontalGradient(listOf(Color(0x80000000), Color.Transparent), w, w + 10 * px), Offset(w, 0f), Size(minOf(10 * px, size.width - w), size.height))
}

@Composable
internal fun ToolsSheet(app: AppState) {
    val t = app.tools
    val presets = app.timerPresets
    // Нетронутый таймер стоит на 1:30 из кода; у своих времён его может не быть — ближайшее из них
    LaunchedEffect(presets) {
        val cur = app.tools
        if (!cur.timerRunning && cur.timerLeft == cur.timerDur && cur.timerDur !in presets) {
            app.tools = cur.timerPreset(presets.minBy { abs(it - cur.timerDur) })
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf("Таймер", "Секундомер").forEachIndexed { i, label ->
            Btn(label, { app.tools = t.copy(tab = i) }, Modifier.weight(1f), if (t.tab == i) Kind.ChipOn else Kind.Chip)
        }
    }
    val big = ts(64.sp, weight = FontWeight.Bold)
    if (t.tab == 0) {
        val until = t.timerUntil
        var now by remember(until) { mutableStateOf(Clock.System.now()) }
        LaunchedEffect(until) {
            if (until == null) return@LaunchedEffect
            while (true) {
                now = Clock.System.now()
                val left = t.timerLeftMs(now)
                if (left == 0L) break
                // Цифра меняется на целой секунде относительно дедлайна.
                delay((left - 1) % 1000 + 1)
            }
        }
        val running = t.timerRunning
        val leftMs = t.timerLeftMs(now)
        val finished = t.timerFinished(now)
        Txt(mmss((leftMs + 999).milliseconds), big, Modifier.fillMaxWidth().padding(vertical = 6.dp), TextAlign.Center)
        // Свои времена из настроек (до десяти) — переносятся на вторую строку
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            presets.forEach { p ->
                Btn(mmss(p.seconds), { app.tools = t.timerPreset(p) }, kind = if (t.timerDur == p) Kind.ChipOn else Kind.Chip)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
            Btn("−15 с", { app.tools = t.timerShift(-15, Clock.System.now()) }, kind = Kind.Ghost)
            Btn(if (finished) "Заново" else if (running) "Пауза" else "Старт", { app.tools = t.timerToggle(Clock.System.now()) }, Modifier.widthIn(min = 140.dp))
            Btn("+15 с", { app.tools = t.timerShift(15, Clock.System.now()) }, kind = Kind.Ghost)
        }
    } else {
        Stopwatch(app)
    }
}

private const val PENDULUM_REST_ANGLE = 0.6f
private const val PENDULUM_RETURN_MS = 400L

private data class PendulumReturn(val since: Instant, val offset: Float) {
    fun offsetAt(now: Instant): Float {
        val progress = ((now - since).inWholeMilliseconds.toFloat() / PENDULUM_RETURN_MS).coerceIn(0f, 1f)
        return offset * (1f - FastOutSlowInEasing.transform(progress))
    }
}

@Composable
private fun Stopwatch(app: AppState) {
    val t = app.tools
    val start = t.swStart
    var returning by remember { mutableStateOf<PendulumReturn?>(null) }
    val reset = returning
    // Новый запуск берёт свежий отсчёт и после паузы сохраняет фазу маятника.
    var frame by remember(start, reset) { mutableStateOf(Clock.System.now()) }
    LaunchedEffect(start, reset) {
        var second = t.stopwatchMs(frame) / 1000
        while (start != null || reset != null) {
            withFrameMillis { frame = Clock.System.now() }
            if (app.tools.swStart != start || returning != reset) break
            if (reset != null && frame - reset.since >= PENDULUM_RETURN_MS.milliseconds) {
                returning = null
            }
            if (start == null && returning == null) break
            val next = t.stopwatchMs(frame) / 1000
            // При пропуске кадров звучит один щелчок на текущей секунде.
            if (start != null && next > second) stopwatchTick(high = next % 2 == 0L)
            second = next
            if (returning != reset) break
        }
    }
    val ms = t.stopwatchMs(frame)
    val angle = (cos(PI * ms / 1000.0) * PENDULUM_REST_ANGLE).toFloat() + (reset?.offsetAt(frame) ?: 0f)
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
        Pendulum(angle, Modifier.size(84.dp, 80.dp))
        Txt(mmss(ms.milliseconds), ts(64.sp, weight = FontWeight.Bold))
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
        Btn("Сброс", {
            returning = PendulumReturn(Clock.System.now(), angle - PENDULUM_REST_ANGLE)
            app.tools = t.stopwatchReset()
        }, kind = Kind.Ghost)
        Btn(if (start != null) "Стоп" else "Старт", { app.tools = t.stopwatchToggle(Clock.System.now()) }, Modifier.widthIn(min = 140.dp))
    }
}

/**
 * Маятник у секундомера: мах — секунда, крайние точки — на смене цифры. На нуле отведён в
 * сторону, как перед отпусканием.
 */
@Composable
private fun Pendulum(angle: Float, modifier: Modifier) {
    val rod = C.Muted
    val rail = C.Border
    val bob = C.Lime
    Canvas(modifier) {
        val cx = size.width / 2
        val top = 3.dp.toPx()
        val r = 9.dp.toPx()
        val len = size.height - top - r - 2.dp.toPx()
        drawLine(rail, Offset(cx - 14.dp.toPx(), top), Offset(cx + 14.dp.toPx(), top), 4.dp.toPx(), StrokeCap.Round)
        val end = Offset(cx + sin(angle) * len, top + cos(angle) * len)
        drawLine(rod, Offset(cx, top), end, 2.5.dp.toPx(), StrokeCap.Round)
        drawCircle(bob, r, end)
    }
}
