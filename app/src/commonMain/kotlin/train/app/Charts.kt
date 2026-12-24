package train.app

import androidx.compose.foundation.layout.size
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.layout.onSizeChanged
import kotlinx.datetime.TimeZone
import kotlin.time.Instant
import train.core.trendPoints
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import train.core.BODYWEIGHT
import train.core.BodyGroup
import train.core.BodyRegion
import train.core.Bucket
import train.core.Measurement
import train.core.Stats
import train.core.StatsPeriod
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import kotlin.uuid.Uuid

// Графики раздела «Замеры». Схема тела нарисована здесь же простыми фигурами — своя, без чужих
// лицензий (docs/DESIGN.md, «Схема тела»)

fun BodyRegion.label() = when (this) {
    BodyRegion.CHEST -> "Грудь"
    BodyRegion.SHOULDERS -> "Плечи"
    BodyRegion.TRAPS -> "Трапеции"
    BodyRegion.UPPER_BACK -> "Широчайшие"
    BodyRegion.LOWER_BACK -> "Поясница"
    BodyRegion.BICEPS -> "Бицепс"
    BodyRegion.TRICEPS -> "Трицепс"
    BodyRegion.FOREARMS -> "Предплечья"
    BodyRegion.ABS -> "Пресс"
    BodyRegion.OBLIQUES -> "Косые"
    BodyRegion.GLUTES -> "Ягодицы"
    BodyRegion.QUADS -> "Квадрицепс"
    BodyRegion.HAMSTRINGS -> "Бицепс бедра"
    BodyRegion.ADDUCTORS -> "Приводящие"
    BodyRegion.CALVES -> "Икры"
}

fun BodyGroup.label() = when (this) {
    BodyGroup.CHEST -> "Грудь"
    BodyGroup.SHOULDERS -> "Плечи"
    BodyGroup.ARMS -> "Руки"
    BodyGroup.CORE -> "Кор"
    BodyGroup.LEGS -> "Ноги"
    BodyGroup.GLUTES -> "Ягодицы"
    BodyGroup.BACK -> "Спина"
}

/** Подходы с дробью: вспомогательная мышца — полподхода. */
fun sets(x: Double): String = if (x == x.roundToInt().toDouble()) x.roundToInt().toString() else num(x)

// Схема тела: фигура 100 × 200, описана левая половина; `pair` — ещё и зеркально справа. Это
// схема, а не анатомический рисунок: всё — многоугольники с острыми углами. Сначала силуэт с
// серебряной кромкой — руки, ноги, торс сливаются в одну фигуру, — поверх гранёные мышцы и
// нейтральные пластины (голова, кисти, колени): грани светлее к свету сверху слева, как на розе

/** Многоугольник: мышца [region] или, без неё, нейтральная пластина. */
private class Part(vararg val xy: Float, val region: BodyRegion? = null, val pair: Boolean = true) {
    fun points(mirror: Boolean) = (xy.indices step 2).map { Offset(if (mirror) 100 - xy[it] else xy[it], xy[it + 1]) }
}

/** Часть на своей стороне: контур и грани — треугольники от середины к рёбрам, у каждой свой свет. */
private class Shape(val part: Part, mirror: Boolean) {
    private val points = part.points(mirror)
    val path = polygon(points)
    val facets: List<Pair<Path, Float>> = run {
        val mid = Offset(points.map { it.x }.average().toFloat(), points.map { it.y }.average().toFloat())
        points.indices.map { i ->
            val a = points[i]
            val b = points[(i + 1) % points.size]
            val out = (a + b) / 2f - mid
            // Нормаль ребра наружу от середины
            val n = Offset(b.y - a.y, a.x - b.x).let { if (it.x * out.x + it.y * out.y < 0) -it else it }
            polygon(listOf(a, b, mid)) to if (n == Offset.Zero) 0f else (n.x * -0.5f + n.y * -0.866f) / n.getDistance()
        }
    }

    fun contains(x: Float, y: Float): Boolean {
        var inside = false
        var j = points.lastIndex
        for (i in points.indices) {
            val p = points[i]
            val q = points[j]
            if ((p.y > y) != (q.y > y) && x < (q.x - p.x) * (y - p.y) / (q.y - p.y) + p.x) inside = !inside
            j = i
        }
        return inside
    }
}

private fun polygon(points: List<Offset>) = Path().apply {
    points.forEachIndexed { i, o -> if (i == 0) moveTo(o.x, o.y) else lineTo(o.x, o.y) }
    close()
}

private fun shapes(parts: List<Part>) = parts.flatMap { p -> listOfNotNull(Shape(p, false), if (p.pair) Shape(p, true) else null) }

private val silhouette = shapes(
    listOf(
        // Голова и шея
        Part(50f, 2f, 44.5f, 3.5f, 41.5f, 8.5f, 42f, 15f, 44.5f, 20.5f, 45f, 27f, 50f, 34f, 55f, 27f, 55.5f, 20.5f, 58f, 15f, 58.5f, 8.5f, 55.5f, 3.5f, pair = false),
        // Торс: плечо, подмышка, талия, бедро, промежность
        Part(50f, 26f, 45f, 26f, 38f, 29.5f, 29f, 32.5f, 27f, 40f, 31f, 48f, 33.5f, 59f, 36.8f, 70f, 36.8f, 80f, 34.5f, 90f, 32.5f, 98f, 38f, 106f, 50f, 111f),
        Part(31f, 32f, 24.5f, 34.8f, 21f, 41f, 20.3f, 50f, 18.4f, 58f, 17.5f, 67f, 15.2f, 76f, 13.6f, 88f, 13.2f, 97f, 18.8f, 98f, 21.7f, 88f, 25.5f, 77f, 28.2f, 67f, 31.2f, 55f, 33f, 46f),
        Part(13.2f, 96f, 11.3f, 103f, 12.3f, 110f, 15.5f, 113.5f, 18.8f, 109f, 19.4f, 103f, 18.8f, 96.5f),
        Part(33f, 95f, 30.6f, 110f, 30.9f, 125f, 33f, 140f, 34f, 148f, 32.6f, 159f, 33.2f, 171f, 35.7f, 184f, 36f, 191f, 42.8f, 191f, 43.2f, 181f, 45.6f, 168f, 46.3f, 157f, 45.6f, 148f, 48.2f, 132f, 50f, 112f, 50f, 105f, 40f, 98f),
        Part(36f, 188f, 33.5f, 195f, 35f, 199f, 43.2f, 199f, 44f, 194f, 42.8f, 188f),
    ),
)

private val arms = listOf(
    Part(18.4f, 68.5f, 21.8f, 68.8f, 21.6f, 78f, 18.6f, 90f, 15.4f, 95.5f, 14.7f, 88f, 16.3f, 77f, region = BodyRegion.FOREARMS),
    Part(22.9f, 69f, 26.6f, 68.8f, 24.5f, 77f, 20.8f, 88f, 17.8f, 95.8f, 19.8f, 90f, 22.6f, 78.5f, region = BodyRegion.FOREARMS),
    Part(14f, 97.2f, 18f, 97.2f, 18.6f, 103f, 17.8f, 108.5f, 15.4f, 111.8f, 13.2f, 109f, 12.4f, 103f),
)

private val front = shapes(
    arms + listOf(
        Part(50f, 3f, 45f, 4.4f, 42.5f, 8.8f, 43f, 13f, 57f, 13f, 57.5f, 8.8f, 55f, 4.4f, pair = false),
        Part(43.1f, 14f, 45.4f, 20f, 48.4f, 23f, 51.6f, 23f, 54.6f, 20f, 56.9f, 14f, pair = false),
        Part(45.9f, 23.5f, 48f, 25f, 49.4f, 32.8f, 46.3f, 31f),
        Part(45f, 27f, 45.4f, 31.4f, 41f, 32.6f, 33.4f, 32.4f, 39f, 30f, region = BodyRegion.TRAPS),
        // Дельта: передний и средний пучок
        Part(32.4f, 33.6f, 36.4f, 34.8f, 34.4f, 40.2f, 31f, 45.6f, 28.8f, 44.4f, 28.9f, 38f, region = BodyRegion.SHOULDERS),
        Part(31.3f, 33.4f, 27.8f, 38f, 27.7f, 45f, 24.5f, 51f, 21.7f, 47.5f, 22f, 41f, 25.2f, 35.7f, region = BodyRegion.SHOULDERS),
        // Грудь: верх и низ
        Part(49.3f, 34.4f, 49.3f, 42.2f, 41f, 43.2f, 34.8f, 41.4f, 37.6f, 35.2f, 43f, 33.6f, region = BodyRegion.CHEST),
        Part(49.3f, 43.3f, 49.3f, 51f, 45f, 54.2f, 37.5f, 53f, 32.4f, 47.6f, 34.1f, 42.6f, 41f, 44.4f, region = BodyRegion.CHEST),
        Part(24.9f, 52.2f, 28.2f, 48f, 30.6f, 49.6f, 30.3f, 57f, 27.8f, 66f, 25f, 68f, 22.6f, 64f, 22.9f, 57f, region = BodyRegion.BICEPS),
        Part(21.3f, 50.2f, 23.7f, 53f, 21.8f, 61f, 21.4f, 66.8f, 18.8f, 66.4f, 19.8f, 58f, region = BodyRegion.TRICEPS),
        Part(33.4f, 51f, 37f, 54.4f, 41.8f, 56.4f, 41.8f, 60.5f, 35.4f, 58.6f, region = BodyRegion.OBLIQUES),
        Part(35.8f, 60f, 41.8f, 62f, 41.8f, 72f, 37.9f, 74f, 37.6f, 69f, region = BodyRegion.OBLIQUES),
        Part(38f, 75.2f, 41.8f, 73.2f, 42.2f, 85f, 43.4f, 93f, 39.5f, 93f, 36f, 88f, 37.9f, 81f, region = BodyRegion.OBLIQUES),
        // Пресс кубиками: три ряда и низ
        Part(43.2f, 57f, 49.3f, 54.6f, 49.3f, 63f, 43f, 63.9f, region = BodyRegion.ABS),
        Part(43f, 65f, 49.3f, 64.1f, 49.3f, 71.6f, 43f, 72.2f, region = BodyRegion.ABS),
        Part(43f, 73.3f, 49.3f, 72.7f, 49.3f, 80.4f, 43.3f, 80.8f, region = BodyRegion.ABS),
        Part(43.4f, 81.9f, 49.3f, 81.5f, 49.3f, 102f, 46.4f, 97f, 44.4f, 91f, region = BodyRegion.ABS),
        // Бедро: наружная, прямая и внутренняя головки
        Part(34.2f, 96.5f, 37.2f, 101f, 35.5f, 113f, 36.2f, 128f, 38.4f, 140f, 35.4f, 143f, 32.8f, 132f, 31.7f, 118f, 32f, 107f, region = BodyRegion.QUADS),
        Part(38.4f, 100f, 42.8f, 106.5f, 44.3f, 118f, 43f, 133f, 40f, 139.5f, 37.4f, 128f, 36.7f, 113f, region = BodyRegion.QUADS),
        Part(45.3f, 121f, 46.6f, 131f, 46f, 140f, 44.2f, 146f, 41.3f, 144f, 41f, 140.4f, 44.1f, 133.6f, region = BodyRegion.QUADS),
        Part(43.4f, 104.5f, 49.1f, 109.6f, 48.8f, 119f, 47.3f, 129f, 45.6f, 118f, region = BodyRegion.ADDUCTORS),
        Part(36f, 145f, 40.2f, 141.6f, 43.4f, 147.6f, 42.4f, 152.6f, 38f, 153.6f, 35.5f, 150f),
        Part(34.3f, 153f, 37.3f, 155.5f, 38f, 168f, 37.4f, 182f, 35f, 175f, 33.6f, 164f, region = BodyRegion.CALVES),
        Part(42.8f, 154.4f, 45.2f, 157.5f, 44.7f, 168f, 42.3f, 179f, 41f, 170f, 41.2f, 160f, region = BodyRegion.CALVES),
        Part(38.4f, 155.5f, 40.2f, 155.5f, 39.9f, 170f, 41.8f, 187f, 38.2f, 187f, 39f, 170f),
        Part(37f, 189f, 41.8f, 189f, 43f, 194.2f, 42.4f, 198f, 35.8f, 198f, 34.6f, 195f),
    ),
)

private val back = shapes(
    arms + listOf(
        Part(50f, 3f, 45f, 4.4f, 42.5f, 8.8f, 43f, 14.5f, 45.4f, 19.6f, 54.6f, 19.6f, 57f, 14.5f, 57.5f, 8.8f, 55f, 4.4f, pair = false),
        // Трапеция: верх и клин к пояснице
        Part(49.5f, 20.8f, 46f, 21f, 45.6f, 26.6f, 38.5f, 30.6f, 32.8f, 32.6f, 38f, 36.4f, 44f, 38.8f, 49.5f, 39.8f, region = BodyRegion.TRAPS),
        Part(49.5f, 41f, 44.2f, 40f, 41.2f, 38.9f, 44f, 48f, 47.3f, 57f, 49.5f, 64f, region = BodyRegion.TRAPS),
        Part(31.4f, 33.4f, 36.6f, 36.8f, 33.4f, 41.4f, 28.4f, 45f, 24.5f, 50.6f, 21.7f, 47f, 22f, 41f, 25.2f, 35.7f, region = BodyRegion.SHOULDERS),
        // Лопатка и крыло широчайшей
        Part(37.6f, 37.5f, 40f, 39.4f, 42.9f, 48.2f, 38f, 47.6f, 32.4f, 47f, 34.2f, 42.2f, region = BodyRegion.UPPER_BACK),
        Part(32.6f, 48.2f, 38f, 48.8f, 43.4f, 49.5f, 46.4f, 58f, 48.6f, 65f, 45.4f, 73f, 41.4f, 80f, 38f, 83.5f, 38f, 71f, 34.8f, 59f, region = BodyRegion.UPPER_BACK),
        Part(49.4f, 66.5f, 49.4f, 94f, 44.6f, 92f, 38.6f, 85.4f, 42.5f, 80.8f, 46.5f, 73.6f, region = BodyRegion.LOWER_BACK),
        Part(21.3f, 49.6f, 24.6f, 52.2f, 24.5f, 60f, 23.6f, 67f, 20.2f, 67f, 18.8f, 64.5f, 20f, 57f, region = BodyRegion.TRICEPS),
        Part(25.8f, 51.6f, 29.2f, 46.6f, 31.3f, 48.8f, 30.1f, 57f, 27.6f, 65.6f, 24.8f, 67f, 25.7f, 60f, region = BodyRegion.TRICEPS),
        Part(49.4f, 95.4f, 49.4f, 110f, 45f, 114.4f, 38f, 114f, 33f, 109f, 32.8f, 101f, 35.4f, 93f, 38.4f, 87f, 44.2f, 93.4f, region = BodyRegion.GLUTES),
        // Бицепс бедра: наружная и внутренняя половины
        Part(32.2f, 110.5f, 37.5f, 115.2f, 40.3f, 115.6f, 40.2f, 130f, 38.6f, 143f, 35.4f, 146.4f, 33.2f, 133f, 31.7f, 121f, region = BodyRegion.HAMSTRINGS),
        Part(41.6f, 115.7f, 45.4f, 115.6f, 49f, 112.4f, 48.2f, 126f, 46f, 138f, 44.8f, 146.4f, 41.6f, 142f, 41.4f, 130f, region = BodyRegion.HAMSTRINGS),
        Part(34.5f, 149.4f, 39.4f, 146.6f, 39.7f, 160f, 38.8f, 171f, 36f, 173f, 33.6f, 162f, region = BodyRegion.CALVES),
        Part(40.8f, 146.6f, 44.8f, 149.4f, 45.5f, 158f, 44.5f, 169f, 41.6f, 173f, 40.4f, 165f, region = BodyRegion.CALVES),
        Part(37.2f, 174.4f, 39.2f, 172.6f, 42.2f, 174.4f, 41.8f, 188f, 37.2f, 188f),
        Part(37.2f, 189.4f, 41.8f, 189.4f, 42.4f, 197.6f, 36.4f, 197.6f),
    ),
)

private val Idle = Color(0xFF363A41)
/** Голова, кисти, колени — не мышцы: темнее незанятой. */
private val Armor = Color(0xFF2C3036)
private val Silhouette = Color(0xFF15181C)
private val Seam = Color(0xFF0C0E10)

/** Шкала нагрузки — как оценки подхода: мало — синий, средне — зелёный, дальше жёлтый, больше всего — красный. */
private val scale = listOf(
    0f to Color(0xFF4F78B0),
    0.4f to Color(0xFF68A47C),
    0.72f to Color(0xFFCFAE62),
    1f to Color(0xFFD37571),
)

/** Цвет участка: без нагрузки — серый, дальше по [scale] от доли самого нагруженного. */
fun loadColor(t: Double): Color {
    if (t <= 0) return Idle
    val x = t.toFloat().coerceIn(0f, 1f)
    val i = scale.indexOfLast { it.first <= x }.coerceAtMost(scale.size - 2)
    val (a, from) = scale[i]
    val (b, to) = scale[i + 1]
    return lerp(from, to, (x - a) / (b - a))
}

/** Тело спереди и сзади, участки подсвечены по подходам за период; тап по мышце — её подходы. */
@Composable
fun BodyMap(stats: Stats, modifier: Modifier = Modifier) {
    val max = stats.regions.maxOfOrNull { it.sets }?.takeIf { it > 0 } ?: 1.0
    var selected by remember { mutableStateOf<BodyRegion?>(null) }
    val pick = { r: BodyRegion? -> selected = if (r == selected) null else r }
    Column(modifier) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            listOf("Спереди" to front, "Сзади" to back).forEach { (title, parts) ->
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Figure(parts, { r -> stats.load(r) / max }, selected, pick, Modifier.fillMaxWidth(0.82f).aspectRatio(0.5f))
                    Txt(title, T.small, Modifier.padding(top = 4.dp))
                }
            }
        }
        Row(Modifier.padding(top = 10.dp).height(20.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val r = selected
            if (r == null) {
                Box(Modifier.width(18.dp).height(8.dp).clip(RoundedCornerShape(2.dp)).background(Idle))
                Txt("нет", T.small, Modifier.padding(end = 6.dp))
                Txt("мало", T.small)
                listOf(0.05, 0.3, 0.55, 0.8, 1.0).forEach { Box(Modifier.width(18.dp).height(8.dp).clip(RoundedCornerShape(2.dp)).background(loadColor(it))) }
                Txt("много", T.small)
            } else {
                val n = stats.load(r)
                Box(Modifier.width(18.dp).height(8.dp).clip(RoundedCornerShape(2.dp)).background(loadColor(n / max)))
                Txt(r.label(), ts(13.sp, C.Soft, FontWeight.Medium))
                Txt(
                    when {
                        n <= 0 -> "не было"
                        n != n.roundToInt().toDouble() -> "${sets(n)} подхода"
                        else -> "${sets(n)} ${plural(n.roundToInt(), "подход", "подхода", "подходов")}"
                    },
                    T.small,
                )
                // Часть тела из нескольких участков — её луч на розе: подход в ней один раз,
                // и спина с тягами и поясницей в разных упражнениях больше любой своей мышцы
                val g = r.group
                if (BodyRegion.entries.count { it.group == g } > 1) Txt("· ${g.whole()} ${sets(stats.load(g))}", T.small)
            }
        }
    }
}

/** «Вся спина», «все ноги» — итог части тела рядом с её мышцей. */
private fun BodyGroup.whole() = when (this) {
    BodyGroup.CORE -> "весь кор"
    BodyGroup.BACK -> "вся спина"
    BodyGroup.ARMS, BodyGroup.LEGS -> "все ${label().lowercase()}"
    else -> label().lowercase()
}

@Composable
private fun Figure(shapes: List<Shape>, load: (BodyRegion) -> Double, selected: BodyRegion?, onTap: (BodyRegion?) -> Unit, modifier: Modifier) {
    val tap by rememberUpdatedState(onTap)
    Spacer(
        modifier.pointerInput(shapes) {
            detectTapGestures { o ->
                val k = size.width / 100f
                val x = o.x / k
                val y = o.y / k
                val muscles = shapes.filter { it.part.region != null }
                // Мимо мышцы на пару единиц — всё равно она: на телефоне кубик пресса шириной с полпальца
                val hit = muscles.lastOrNull { it.contains(x, y) }
                    ?: muscles.map { it to it.path.getBounds().inflate(2.5f) }.filter { it.second.contains(Offset(x, y)) }
                        .minByOrNull { (it.second.center - Offset(x, y)).getDistance() }?.first
                tap(hit?.part?.region)
            }
        }.drawWithCache {
            // Граней сотни, а экран при прокрутке перерисовывается каждый кадр — фигура рисуется раз, в картинку
            val image = ImageBitmap(size.width.toInt().coerceAtLeast(1), size.height.toInt().coerceAtLeast(1))
            val k = size.width / 100f
            CanvasDrawScope().draw(this, layoutDirection, Canvas(image), size) {
                scale(k, k, pivot = Offset.Zero) { figure(shapes, load) }
            }
            val outline = shapes.filter { selected != null && it.part.region == selected }
            onDrawBehind {
                drawImage(image)
                scale(k, k, pivot = Offset.Zero) { outline.forEach { drawPath(it.path, C.Text, style = Stroke(1.2f, join = StrokeJoin.Round)) } }
            }
        },
    )
}

private val figureRim = Brush.linearGradient(
    0f to Color(0xFFC9CFD6), 0.3f to Color(0xFF646B74), 0.6f to Color(0xFF3A4047), 0.85f to Color(0xFF8B929B), 1f to Color(0xFF454B53),
    start = Offset(10f, 0f), end = Offset(90f, 200f),
)

private fun DrawScope.figure(shapes: List<Shape>, load: (BodyRegion) -> Double) {
    // Кромка — обводка всех частей силуэта под общей заливкой: внутренние стыки она закрывает
    silhouette.forEach { drawPath(it.path, figureRim, style = Stroke(1.5f, join = StrokeJoin.Round)) }
    silhouette.forEach { drawPath(it.path, Silhouette) }
    shapes.forEach { s ->
        val color = s.part.region?.let { loadColor(load(it)) } ?: Armor
        drawPath(s.path, color)
        s.facets.forEach { (facet, light) ->
            drawPath(facet, if (light > 0) lerp(color, Color.White, 0.24f * light) else lerp(color, Color.Black, -0.36f * light))
        }
        drawPath(s.path, Seam, style = Stroke(0.6f, join = StrokeJoin.Round))
    }
}

/** Порядок по кругу: соседи на розе — соседи на теле. */
private val roseOrder = listOf(BodyGroup.SHOULDERS, BodyGroup.CHEST, BodyGroup.ARMS, BodyGroup.CORE, BodyGroup.LEGS, BodyGroup.GLUTES, BodyGroup.BACK)

private val roseRim = metal(
    135f, 0f to Color(0xFFE8EBEE), 0.22f to Color(0xFF6B727B), 0.5f to Color(0xFF343A41), 0.8f to Color(0xFFAAB1BA), 1f to Color(0xFF4A5058),
)

/**
 * «Роза ветров»: подходы по частям тела, лучи нормированы по самой нагруженной. Лепестки гранёные,
 * цвет вершины — по [scale], как на схеме тела. Тап по части — её мышцы строкой под розой.
 */
@Composable
fun Rose(stats: Stats, modifier: Modifier = Modifier) {
    val values = roseOrder.map { stats.load(it) }
    val max = values.maxOrNull()?.takeIf { it > 0 } ?: 1.0
    val tm = rememberTextMeasurer()
    var selected by remember { mutableStateOf<BodyGroup?>(null) }
    val pick = { g: BodyGroup? -> selected = if (g == selected) null else g }
    val n = roseOrder.size
    Column(modifier) {
        Canvas(
            Modifier.fillMaxWidth().aspectRatio(344f / 296f).semantics {
                contentDescription = "Подходы по частям тела: " + roseOrder.indices.joinToString { "${roseOrder[it].label().lowercase()} ${sets(values[it])}" }
                customActions = roseOrder.map { g -> CustomAccessibilityAction("${g.label()}: мышцы") { pick(g); true } }
            }.pointerInput(Unit) {
                detectTapGestures { o ->
                    val c = Offset(size.width / 2f, size.width * 150f / 344f)
                    val turn = atan2(o.y - c.y, o.x - c.x) / (2 * PI) + 0.25
                    pick(roseOrder[((turn * n).roundToInt() + n) % n])
                }
            },
        ) {
            val k = size.width / 344f
            val c = Offset(172 * k, 150 * k)
            val r = 104 * k
            fun at(i: Int, part: Float): Offset {
                val a = -PI / 2 + 2 * PI * i / n
                return Offset(c.x + (r * part * cos(a)).toFloat(), c.y + (r * part * sin(a)).toFloat())
            }
            fun polygon(points: List<Offset>) = Path().apply {
                points.forEachIndexed { i, p -> if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y) }
                close()
            }
            fun ring(part: (Int) -> Float) = polygon(List(n) { at(it, part(it)) })
            val edge = Stroke(1.5.dp.toPx(), join = StrokeJoin.Round)
            drawPath(ring { 1f }, Color(0xFF22262B))
            drawPath(ring { 2f / 3 }, Color(0xFF1D2025))
            drawPath(ring { 1f / 3 }, Color(0xFF181B1F))
            drawPath(ring { 1f }, roseRim, style = edge)
            repeat(n) { drawLine(Color(0xFF343940), c, at(it, 1f), 1.dp.toPx()) }
            val shares = values.map { (it / max).toFloat() }
            val gold = Brush.radialGradient(listOf(Color(0xFF53642F), Color(0xFFB3CF67)), c, r, TileMode.Clamp)
            repeat(n) { i ->
                val a = at(i, shares[i])
                val b = at((i + 1) % n, shares[(i + 1) % n])
                val mid = (a + b) / 2f
                polygon(listOf(c, a, mid)).let {
                    drawPath(it, gold)
                    drawPath(it, Color.White.copy(alpha = 0.03f + 0.04f * ((i + 1) % 3)))
                }
                polygon(listOf(c, mid, b)).let {
                    drawPath(it, gold)
                    drawPath(it, Color.Black.copy(alpha = 0.2f + 0.05f * (i % 3)))
                }
            }
            drawPath(ring { shares[it] }, Color(0xFFD3E69A), style = edge)
            repeat(n) { i ->
                val p = at(i, shares[i])
                val d = 5.dp.toPx()
                val gem = polygon(listOf(p - Offset(0f, d), p + Offset(d, 0f), p + Offset(0f, d), p - Offset(d, 0f)))
                drawPath(gem, loadColor(shares[i].toDouble()))
                drawPath(gem, Seam, style = Stroke(1.5.dp.toPx()))
                val on = roseOrder[i] == selected
                val t1 = tm.measure(roseOrder[i].label(), ts(13.sp, if (on) C.Lime else C.Muted))
                val t2 = tm.measure(sets(values[i]), ts(15.sp, if (on) C.Lime else C.Text, FontWeight.Bold))
                val o = at(i, 132f / 104)
                val h = t1.size.height + t2.size.height
                // Боковая подпись не заходит на вершину: длинное «Ягодицы» отодвигается к краю
                val tip = at(i, 1f).x
                val free = 8.dp.toPx()
                val half = maxOf(t1.size.width, t2.size.width) / 2f
                val mid = when {
                    tip < c.x - r / 2 -> minOf(o.x, tip - free - half)
                    tip > c.x + r / 2 -> maxOf(o.x, tip + free + half)
                    else -> o.x
                }.coerceIn(half, maxOf(half, size.width - half))
                fun x(w: Int) = mid - w / 2f
                drawText(t1, topLeft = Offset(x(t1.size.width), o.y - h / 2))
                drawText(t2, topLeft = Offset(x(t2.size.width), o.y - h / 2 + t1.size.height))
            }
        }
        val g = selected
        Txt(
            if (g == null) "Цвет вершины — как на схеме тела"
            else BodyRegion.entries.filter { it.group == g }.joinToString(" · ") { "${it.label()} ${sets(stats.load(it))}" },
            T.meta, Modifier.fillMaxWidth(), align = TextAlign.Center,
        )
    }
}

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
    val axis = ts(10.sp, C.Faint)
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
    val density = androidx.compose.ui.platform.LocalDensity.current.density
    val geometry = remember(ordered, chartSize, density) {
        ordered.takeIf { it.isNotEmpty() }?.let { LineGeometry(it, chartSize, density) }
    }
    val tm = rememberTextMeasurer()
    val axis = ts(10.sp, C.Faint)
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
                        val dx = kotlin.math.abs(positions[i].x - p.x)
                        if (dx > distance) break
                        if (dx < distance || kotlin.math.abs(positions[i].y - p.y) < kotlin.math.abs(positions[best].y - p.y)) {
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
                    drawLine(Color(0x14FFFFFF), Offset(g.left, g.y(value)), Offset(size.width, g.y(value)), 1.dp.toPx())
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

fun weightPoints(all: List<Measurement>, from: kotlinx.datetime.LocalDate): Pair<List<Measurement>, Boolean> =
    trendPoints(all, BODYWEIGHT, from, TimeZone.currentSystemDefault())
