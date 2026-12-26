package train.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.time.Instant
import kotlin.uuid.Uuid
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import train.core.BODYWEIGHT
import train.core.Bucket
import train.core.Measurement
import train.core.StatsPeriod
import train.core.trendPoints

// Графики раздела «Замеры» и истории упражнения

/** «45м», «1ч20», «12ч» */
fun hm(minutes: Int): String = when {
    minutes < 60 -> "${minutes}м"
    minutes % 60 == 0 || minutes >= 600 -> "${minutes / 60}ч"
    else -> "${minutes / 60}ч${(minutes % 60).toString().padStart(2, '0')}"
}

/** Часы тренировок столбиками: по дням (неделя, месяц), неделям (3 месяца), месяцам (год). */
@Composable
fun HoursChart(period: StatsPeriod, buckets: List<Bucket>, minutes: List<Int>, modifier: Modifier = Modifier) {
    val max = minutes.maxOrNull()?.takeIf { it > 0 } ?: 1
    val n = buckets.size
    val tm = rememberTextMeasurer()
    val axis = T.axis
    val value = ts(10.sp, C.Muted)
    // Подписи рисуются поверх, а не в колонке столбика: в месяце столбик уже «30» и «1ч10»
    Canvas(modifier.fillMaxWidth().height(114.dp)) {
        val labelH = 16.dp.toPx()
        val top = 14.dp.toPx()
        val bottom = size.height - labelH
        val gap = (if (n > 20) 2.dp else 4.dp).toPx()
        val w = (size.width - gap * (n - 1)) / n
        val last = minutes.indexOfLast { it > 0 }
        drawLine(Color(0x1FFFFFFF), Offset(0f, bottom + 0.5f), Offset(size.width, bottom + 0.5f), 1.dp.toPx())
        // Значения: у редких столбиков — все, у частых — только максимум, чтобы не слиплись
        val valued = minutes.indices.filter { minutes[it] > 0 && (n <= 13 || minutes[it] == max) }
            .let { if (n <= 13) it else it.take(1) }
        minutes.forEachIndexed { i, m ->
            val x = i * (w + gap)
            if (m <= 0) {
                drawRect(C.Key, Offset(x, bottom - 3.dp.toPx()), Size(w, 3.dp.toPx()))
                return@forEachIndexed
            }
            val h = maxOf((bottom - top) * m / max, 2.dp.toPx())
            drawRoundRect(if (i == last) C.Lime else Color(0xFF8EA653), Offset(x, bottom - h), Size(w, h), CornerRadius(minOf(2.dp.toPx(), w / 2)))
            if (i in valued) {
                val t = tm.measure(hm(m), value)
                val cx = (x + w / 2 - t.size.width / 2).coerceIn(0f, size.width - t.size.width)
                drawText(t, topLeft = Offset(cx, bottom - h - t.size.height - 1.dp.toPx()))
            }
        }
        buckets.forEachIndexed { i, b ->
            val labelled = when (period) {
                StatsPeriod.MONTH -> (n - 1 - i) % 5 == 0
                StatsPeriod.QUARTER -> (n - 1 - i) % 3 == 0
                else -> true
            }
            if (!labelled) return@forEachIndexed
            val t = tm.measure(
                when (period) {
                    StatsPeriod.WEEK -> b.from.weekday()
                    StatsPeriod.MONTH -> b.from.day.toString()
                    StatsPeriod.QUARTER -> b.from.dm()
                    StatsPeriod.YEAR -> b.from.monthAlone()
                },
                axis,
            )
            val cx = (i * (w + gap) + w / 2 - t.size.width / 2).coerceIn(0f, size.width - t.size.width)
            drawText(t, topLeft = Offset(cx, size.height - t.size.height))
        }
    }
}

/** Универсальная точка; подпись может описывать лучший подход вместо одного числа. */
data class ChartPoint(val at: Instant, val value: Double, val filled: Boolean, val label: String? = null, val workoutId: Uuid? = null)

/** Общая геометрия для рисования и попадания пальцем в точку. */
private class LineGeometry(points: List<ChartPoint>, size: IntSize, density: Float) {
    val left = 42f * density
    private val right = maxOf(left, size.width - 8f * density)
    private val top = 12f * density
    private val bottom = maxOf(top, size.height - 22f * density)
    val low = points.minOf { it.value } - 0.5
    val high = points.maxOf { it.value } + 0.5
    private val first = points.first().at.toEpochMilliseconds()
    private val span = points.last().at.toEpochMilliseconds() - first
    fun y(value: Double) = (bottom - (bottom - top) * ((value - low) / (high - low))).toFloat()
    fun position(point: ChartPoint) = Offset(
        if (span == 0L) (left + right) / 2 else
            (left + (right - left) * ((point.at.toEpochMilliseconds() - first).toDouble() / span)).toFloat(),
        y(point.value),
    )
}

@Composable
fun LineChart(
    points: List<ChartPoint>, unit: String, modifier: Modifier = Modifier, title: String = "График",
    /** Линия вместо отрезков между точками — сглаженные значения в порядке времени; точки тогда серые. */
    smooth: List<Double>? = null,
    selectedWorkout: Uuid? = null,
    onWorkout: ((Uuid) -> Unit)? = null,
) {
    val ordered = remember(points) { points.filter { it.value.isFinite() }.sortedBy { it.at } }
    var local by remember(ordered) { mutableStateOf<ChartPoint?>(null) }
    val callback by rememberUpdatedState(onWorkout)
    val selected = if (onWorkout == null) local else ordered.find { it.workoutId == selectedWorkout }
    fun pick(point: ChartPoint?) {
        if (callback == null) local = point else point?.workoutId?.let { callback?.invoke(it) }
    }
    var chartSize by remember { mutableStateOf(IntSize.Zero) }
    val density = LocalDensity.current.density
    val geometry = remember(ordered, chartSize, density) {
        ordered.takeIf { it.isNotEmpty() }?.let { LineGeometry(it, chartSize, density) }
    }
    val tm = rememberTextMeasurer()
    val axis = T.axis
    val line = smooth?.takeIf { it.size == ordered.size }
    fun caption(point: ChartPoint) = "${point.at.date().dayMonth()} ${point.at.date().year} · ${point.label ?: "${num(point.value)} $unit"}"
    // При движении пальца меняется только выбор, геометрия и подписи остаются прежними.
    val positions = remember(geometry) { geometry?.let { ordered.map(it::position) }.orEmpty() }
    val path = remember(geometry, line) {
        if (geometry == null || positions.size < 2) null
        else curve(if (line == null) positions else positions.mapIndexed { i, p ->
            Offset(p.x, geometry.y(line[i].coerceIn(geometry.low, geometry.high)))
        })
    }
    val actions = remember(ordered, unit) {
        ordered.map { point -> CustomAccessibilityAction(caption(point)) { pick(point); true } }
    }
    Column(modifier) {
        Canvas(Modifier.fillMaxWidth().height(150.dp).onSizeChanged { chartSize = it }
            .semantics {
                contentDescription = title
                customActions = actions
            }.pointerInput(ordered, geometry) {
                detectTapGestures { tap ->
                    pick(geometry?.let { g ->
                        ordered.minByOrNull { (g.position(it) - tap).getDistanceSquared() }
                            ?.takeIf { (g.position(it) - tap).getDistance() <= 24 * density }
                    })
                }
            }.pointerInput(ordered, geometry, onWorkout != null) {
                if (onWorkout == null) return@pointerInput
                if (positions.isEmpty()) return@pointerInput
                // Высота различает тренировки одного дня.
                fun nearest(p: Offset): ChartPoint {
                    var best = 0
                    var distance = Float.POSITIVE_INFINITY
                    for (i in positions.indices) {
                        val dx = abs(positions[i].x - p.x)
                        if (dx > distance) break
                        if (dx < distance || abs(positions[i].y - p.y) < abs(positions[best].y - p.y)) {
                            best = i
                            distance = dx
                        }
                    }
                    return ordered[best]
                }
                detectHorizontalDragGestures(onDragStart = { pick(nearest(it)) }) { change, _ ->
                    pick(nearest(change.position))
                }
            }) {
            val g = geometry ?: return@Canvas
            listOf(g.high - 0.5, (g.high + g.low) / 2, g.low + 0.5)
                .map { (it * 10).roundToInt() / 10.0 }.distinct().forEach { value ->
                    drawLine(C.Glare, Offset(g.left, g.y(value)), Offset(size.width, g.y(value)), 1.dp.toPx())
                    val text = tm.measure(num(value), axis)
                    drawText(text, topLeft = Offset(g.left - text.size.width - 6.dp.toPx(), g.y(value) - text.size.height / 2))
                }
            if (path != null) {
                drawPath(path, C.Lime, style = Stroke((if (line == null) 2 else 3).dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            val dot = if (line == null) C.Lime else Dot
            ordered.forEachIndexed { i, point ->
                val pos = positions[i]
                if (point == selected) {
                    if (onWorkout != null) drawLine(C.Soft.copy(alpha = 0.45f), Offset(pos.x, 6.dp.toPx()),
                        Offset(pos.x, size.height - 20.dp.toPx()), 1.dp.toPx())
                    drawCircle(C.Lime.copy(alpha = 0.2f), 10.dp.toPx(), pos)
                }
                drawCircle(if (point.filled) dot else C.Card, 4.dp.toPx(), pos)
                if (!point.filled) drawCircle(dot, 4.dp.toPx(), pos, style = Stroke(1.5.dp.toPx()))
            }
            val first = tm.measure(ordered.first().at.date().dm(), axis)
            drawText(first, topLeft = Offset(g.left, size.height - first.size.height))
            if (ordered.last().at.date() != ordered.first().at.date()) {
                val last = tm.measure(ordered.last().at.date().dm(), axis)
                drawText(last, topLeft = Offset(size.width - last.size.width, size.height - last.size.height))
            }
        }
        Txt(selected?.let { caption(it) } ?: "Коснись точки — дата и значение", T.small, Modifier.padding(top = 6.dp))
    }
}

/** Залитая точка — вес после тренировки, по которому считан её объём. */
@Composable
fun WeightChart(points: List<Measurement>, smooth: List<Double>, modifier: Modifier = Modifier) = LineChart(
    points.map { ChartPoint(it.measuredAt, it.value, it.workoutId != null) }, "кг", modifier, "График: Вес", smooth,
)

/**
 * Скруглённая линия через все точки — монотонный кубический сплайн: между соседними точками не
 * выходит за их значения, поэтому не рисует пиков и провалов, которых в замерах не было.
 */
internal fun curve(points: List<Offset>): Path = Path().apply {
    val p = points.filterIndexed { i, o -> i == 0 || o.x > points[i - 1].x }
    if (p.isEmpty()) return@apply
    moveTo(p[0].x, p[0].y)
    if (p.size == 1) return@apply
    val slopes = List(p.size - 1) { (p[it + 1].y - p[it].y) / (p[it + 1].x - p[it].x) }
    val tangents = p.indices.map { i ->
        val a = slopes.getOrElse(i - 1) { slopes.first() }
        val b = slopes.getOrElse(i) { slopes.last() }
        // Среднее гармоническое; на вершине и впадине касательная горизонтальна
        if (a * b <= 0) 0f else 2 * a * b / (a + b)
    }
    for (i in slopes.indices) {
        val h = (p[i + 1].x - p[i].x) / 3
        cubicTo(p[i].x + h, p[i].y + tangents[i] * h, p[i + 1].x - h, p[i + 1].y - tangents[i + 1] * h, p[i + 1].x, p[i + 1].y)
    }
}

private val Dot = Color(0xFF8D97A3)

/** Точки рисуются, а не пишутся знаками ● ○: в шрифте веб-версии их нет. */
@Composable
fun WeightLegend(modifier: Modifier = Modifier) = Row(modifier, verticalAlignment = Alignment.CenterVertically) {
    @Composable
    fun dot(filled: Boolean) = Spacer(
        Modifier.padding(end = 5.dp).size(8.dp).drawBehind {
            val s = 1.5.dp.toPx()
            if (filled) drawCircle(Dot) else drawCircle(Dot, (size.minDimension - s) / 2, style = Stroke(s))
        },
    )
    dot(true)
    Txt("после тренировки", T.small, Modifier.padding(end = 10.dp))
    dot(false)
    Txt("отдельно, линия — сглаженный", T.small)
}

/** Ход замера в строке: серая кривая, последняя точка — лайм. Точки — через равные шаги. */
@Composable
fun Sparkline(values: List<Double>, modifier: Modifier) = Canvas(modifier) {
    val low = values.min()
    val span = (values.max() - low).takeIf { it > 0 } ?: 1.0
    val pad = 3.dp.toPx()
    fun at(i: Int) = Offset(
        pad + (size.width - 2 * pad) * i / (values.size - 1).coerceAtLeast(1),
        size.height - pad - ((size.height - 2 * pad) * ((values[i] - low) / span)).toFloat(),
    )
    val path = curve(values.indices.map(::at))
    drawPath(path, Dot, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    drawCircle(C.Lime, 3.dp.toPx(), at(values.lastIndex))
}

fun weightPoints(all: List<Measurement>, from: LocalDate): Pair<List<Measurement>, Boolean> =
    trendPoints(all, BODYWEIGHT, from, TimeZone.currentSystemDefault())
