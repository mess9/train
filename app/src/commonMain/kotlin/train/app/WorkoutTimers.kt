package train.app

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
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
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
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

/** Отдых внизу экрана: по плану — обратный отсчёт ([PlannedRest]), вне плана — сколько прошло ([OpenRest]). */
@Composable
internal fun RestBar(app: AppState, rest: RestTimer, now: Instant) {
    val until = rest.until
    if (until == null) OpenRest(app, rest, now) else PlannedRest(app, rest, until, now)
}

/** Отдыха в плане нет: спешить некуда, поэтому тихая строка с часами, без заливки и шкалы. */
@Composable
private fun OpenRest(app: AppState, rest: RestTimer, now: Instant) {
    Row(
        Modifier.fillMaxWidth().background(C.Bar).padding(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Ico(Icon.Clock, 18.dp, C.Muted)
        Txt(rest.label, T.meta, Modifier.weight(1f), maxLines = 1)
        Txt(mmss(now - rest.since), ts(22.sp, C.Soft, FontWeight.SemiBold).copy(fontFeatureSettings = "tnum"), maxLines = 1)
        Btn("Скрыть", { app.rest = null }, kind = Kind.Chip)
    }
}

/** Остаток — сплошной заливкой на всю плашку, она убывает влево; ±15 с прокручивают шкалу. */
@Composable
private fun PlannedRest(app: AppState, rest: RestTimer, until: Instant, now: Instant) {
    val dial = remember(rest.since) { Animatable(0f) }
    var shift by remember(rest.since) { mutableStateOf(0) }
    LaunchedEffect(shift) {
        if (shift == 0 || reducedMotion()) return@LaunchedEffect
        val direction = if (shift > 0) 1f else -1f
        dial.snapTo(-direction)
        dial.animateTo(direction / 15, tween(Motion.QUICK))
        dial.animateTo(0f, tween(50))
    }
    fun adjust(seconds: Int) {
        app.rest = rest.shift(seconds, Clock.System.now())
        shift = (abs(shift) + 1) * (if (seconds > 0) 1 else -1)
    }
    val left = until - now
    val fill = remainderFill(until, left.inWholeMilliseconds, rest.total * 1000L)
    Row(
        Modifier.fillMaxWidth().background(restBody).drawBehind {
            fill()
            val step = 6.dp.toPx()
            val start = dial.value * step * 5
            for (i in -5..(size.width / step).toInt() + 5) {
                val x = start + i * step
                val major = i % 5 == 0
                drawLine(C.Lime.copy(alpha = if (major) 0.72f else 0.32f),
                    Offset(x, 0f), Offset(x, (if (major) 7 else 4).dp.toPx()), 1.dp.toPx())
            }
        }.padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Txt(rest.label, ts(13.sp, Color(0xFFD6DCCB)), maxLines = 1)
            Txt(
                if (left.isPositive()) mmss(left + 999.milliseconds) else "пора",
                ts(38.sp, if (left.isPositive()) C.Text else C.Lime, FontWeight.Bold).copy(lineHeight = 42.sp, fontFeatureSettings = "tnum"),
                Modifier.graphicsLayer { translationY = -dial.value * 5.dp.toPx() },
                maxLines = 1,
            )
        }
        Btn("−15", { adjust(-15) }, kind = Kind.Chip)
        Btn("+15", { adjust(15) }, kind = Kind.Chip)
        Btn("Скрыть", { app.rest = null }, kind = Kind.Chip)
    }
}

private const val FILL_STEP_MS = 66L

/**
 * Заливка остатка до [until]; null — стоит на [leftMs]. Край ползёт медленно, поэтому перерисовка —
 * только когда он сдвинулся на пиксель, и не чаще 15 раз в секунду: в вебе каждая — весь холст, то
 * есть батарея. Сдвиг срока, пауза и новый пресет доезжают плавно.
 */
@Composable
private fun remainderFill(until: Instant?, leftMs: Long, fullMs: Long): DrawScope.() -> Unit {
    fun share(at: Instant): Float {
        val left = if (until == null) leftMs else (until - at).inWholeMilliseconds
        return (left.toFloat() / fullMs).coerceIn(0f, 1f)
    }
    val fill = remember { Animatable(share(Clock.System.now())) }
    val width = remember { floatArrayOf(0f) }
    LaunchedEffect(until, fullMs, if (until == null) leftMs else null) {
        fill.animateTo(share(Clock.System.now() + Motion.MOVE.milliseconds), motion(Motion.MOVE))
        while (until != null && fill.value > 0f) {
            val pixel = if (width[0] > 0f) (fullMs / width[0]).toLong() else FILL_STEP_MS
            delay(if (reducedMotion()) 1000 else pixel.coerceIn(FILL_STEP_MS, 1000))
            // Свёрнутое приложение кадров не получает — ждём вместе с ним
            withFrameMillis { }
            fill.snapTo(share(Clock.System.now()))
        }
    }
    return {
        width[0] = size.width
        restFill(fill.value)
    }
}

private fun DrawScope.restFill(share: Float) {
    val px = 1.dp.toPx()
    // Утоплено: тень под верхним краем
    drawRect(Brush.verticalGradient(listOf(C.Shade, Color.Transparent), 0f, 6 * px), size = Size(size.width, 6 * px))
    val w = size.width * share
    if (w < 2 * px) return
    drawRect(restFill, size = Size(w, size.height))
    drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color(0x33000000)), size.height - 14 * px, size.height), Offset(0f, size.height - 14 * px), Size(w, 14 * px))
    drawRect(Color(0x2EFFFFFF), size = Size(w, px))
    drawRect(Color(0xFFA3BD66), Offset(w - 2 * px, 0f), Size(2 * px, size.height))
    drawRect(Brush.horizontalGradient(listOf(C.Shade, Color.Transparent), w, w + 10 * px), Offset(w, 0f), Size(minOf(10 * px, size.width - w), size.height))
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
    Segments(listOf("Таймер", "Секундомер"), t.tab) { app.tools = t.copy(tab = it) }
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
        TimerPlate(until, leftMs, t.timerDur * 1000L, finished)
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
            Btn(if (finished) "Заново" else if (running) "Пауза" else "Старт", { app.tools = t.timerToggle(Clock.System.now()) }, Modifier.widthIn(min = 140.dp), held = running && !finished)
            Btn("+15 с", { app.tools = t.timerShift(15, Clock.System.now()) }, kind = Kind.Ghost)
        }
    } else {
        Stopwatch(app)
    }
}

/** Остаток ручного таймера — крупно, поверх заливки: она убывает, как у отдыха ([RestBar]). */
@Composable
private fun TimerPlate(until: Instant?, leftMs: Long, totalMs: Long, finished: Boolean) {
    // «+15 с» сверх пресета — полная плашка теперь новый остаток, иначе она стояла бы на месте
    var full by remember(totalMs) { mutableStateOf(totalMs.coerceAtLeast(1)) }
    if (leftMs > full) full = leftMs else if (until == null && leftMs == totalMs && leftMs > 0) full = leftMs
    TimePlate(mmss((leftMs + 999).milliseconds), if (finished) C.Lime else C.Text, remainderFill(until, leftMs, full))
}

/** Утопленная плашка с крупными цифрами таймера и секундомера; [behind] — рисунок за ними, под насечкой. */
@Composable
private fun TimePlate(text: String, color: Color, behind: DrawScope.() -> Unit) {
    Box(
        Modifier.fillMaxWidth().padding(vertical = 6.dp).height(132.dp).recessed(Color(0xFF14171A), Round.M).drawBehind(behind).knurled(),
        contentAlignment = Alignment.Center,
    ) {
        Txt(text, ts(76.sp, color, FontWeight.Bold).copy(fontFeatureSettings = "tnum"))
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
            // Не чаще 60 кадров в секунду: на экране 120 Гц пауза пропускает каждый второй. Без анимаций
            // маятник стоит, и кадр нужен только на смене цифры
            delay(if (reducedMotion()) 1000 - t.stopwatchMs(Clock.System.now()) % 1000 else 10)
            withFrameMillis { frame = Clock.System.now() }
            if (app.tools.swStart != start || returning != reset) break
            if (reset != null && frame - reset.since >= PENDULUM_RETURN_MS.milliseconds) {
                returning = null
            }
            if (start == null && returning == null) break
            val next = t.stopwatchMs(frame) / 1000
            // При пропуске кадров звучит один звук: отметка четверти, если она пройдена, иначе текущая секунда.
            if (start != null && next > second) {
                val quarter = next / 15 * 15
                beep(Signal.stopwatch(if (quarter > second) quarter else next))
            }
            second = next
            if (returning != reset) break
        }
    }
    // Кадр читают только рисунок и клик: прочти его сама функция — плашка с кнопками собиралась бы заново на каждый
    val text by remember(t, reset) { derivedStateOf { mmss(t.stopwatchMs(frame).milliseconds) } }
    fun angle() = if (reducedMotion()) PENDULUM_REST_ANGLE else (cos(PI * t.stopwatchMs(frame) / 1000.0) * PENDULUM_REST_ANGLE).toFloat() + (reset?.offsetAt(frame) ?: 0f)
    TimePlate(text, C.Text) { pendulum(angle()) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
        Btn("Сброс", {
            if (!reducedMotion()) returning = PendulumReturn(Clock.System.now(), angle() - PENDULUM_REST_ANGLE)
            app.tools = t.stopwatchReset()
        }, kind = Kind.Ghost)
        Btn(if (start != null) "Стоп" else "Старт", { app.tools = t.stopwatchToggle(Clock.System.now()) }, Modifier.widthIn(min = 140.dp), held = start != null)
    }
}

private val weight = Brush.linearGradient(
    0f to Color(0xFF7B848E), 0.3f to Color(0xFF454B53), 0.7f to Color(0xFF23272C), 1f to Color(0xFF3A4047),
    start = Offset(-1f, -1f), end = Offset(1f, 1f),
)

/**
 * Маятник за цифрами секундомера: мах — секунда, крайние точки — на смене цифры, размах — вся
 * плашка. На нуле отведён в сторону, как перед отпусканием. Подвес — выше плашки, груз — блин с
 * торца: тёмный, чтобы белые цифры поверх читались.
 */
private fun DrawScope.pendulum(angle: Float) {
    val r = 27.dp.toPx()
    val len = (size.width / 2 - r - 10.dp.toPx()) / sin(PENDULUM_REST_ANGLE)
    val pivot = Offset(size.width / 2, size.height - r - 10.dp.toPx() - len)
    val end = pivot + Offset(sin(angle) * len, cos(angle) * len)
    drawLine(Color(0xFF4A5058), pivot, end, 3.dp.toPx())
    drawCircle(Color(0x66000000), r, end + Offset(0f, 3.dp.toPx()))
    withTransform({
        translate(end.x, end.y)
        scale(r, r, Offset.Zero)
    }) {
        drawCircle(weight, 1f, Offset.Zero)
        drawCircle(Color(0xFF8B939D), 1f, Offset.Zero, style = Stroke(0.05f))
        drawCircle(C.Shade, 0.72f, Offset.Zero, style = Stroke(0.06f))
        drawCircle(Color(0xFF14171A), 0.34f, Offset.Zero)
        drawCircle(C.Lime, 0.2f, Offset.Zero)
    }
}
