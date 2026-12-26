package train.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.sqrt
import train.core.Dumbbell
import train.core.Gear
import train.core.Pack
import train.core.kg
import train.core.sideText

// Блины плашмя, с надписью на каждом: груз, который набирают поштучно, и что навесить на сторону

/** Диаметр блина: площадь растёт с весом, как у [DumbbellArt], но надпись читается и на самом лёгком. */
private fun Gear.faceSize(type: Int, biggest: Dp): Dp {
    val heaviest = plates.maxOf { it.weight }
    return biggest * sqrt(plates[type].weight / heaviest).toFloat().coerceIn(0.62f, 1f)
}

/** [count] одинаковых блинов веером: у переднего видна надпись, остальные выглядывают справа. */
@Composable
private fun PlateFaces(gear: Gear, type: Int, count: Int, biggest: Dp, hot: Color? = null) {
    val d = gear.faceSize(type, biggest)
    val step = d * 0.26f
    val metal = gear.plates[type].material.metal()
    val text = rememberTextMeasurer().measure(gear.plates[type].label, ts((d.value * 0.27f).sp, weight = FontWeight.Bold))
    Canvas(Modifier.size(d + step * (count - 1), d)) {
        val r = d.toPx() / 2
        for (k in count - 1 downTo 0) face(Offset(r + k * step.toPx(), r), r, metal, hot, text.takeIf { k == 0 })
    }
}

/** Блин анфас: сталь или чёрный чугун, как на гантели; углубление, посадочное отверстие, надпись. */
private fun DrawScope.face(c: Offset, r: Float, metal: Boolean, hot: Color?, text: TextLayoutResult?) {
    val stops = (if (metal) chromeStops else ironStops).map { (at, color) -> at to if (hot == null) color else lerp(color, hot, 0.6f) }
    val brush = Brush.verticalGradient(*stops.toTypedArray(), startY = c.y - r * 1.1f, endY = c.y + r * 1.6f)
    drawCircle(brush, r, c)
    // Из-под переднего виден только край: проточка на нём читалась бы как ещё один блин
    if (text == null) return drawCircle(hot ?: Color(0xFF07080A), r - 0.6.dp.toPx(), c, style = Stroke(1.2.dp.toPx()))
    // Тарелка: обод выше середины
    drawCircle(if (metal || hot != null) Color(0x33FFFFFF) else Color(0x26000000), r * 0.84f, c)
    drawCircle(C.Shade, r * 0.84f, c, style = Stroke(1.dp.toPx()))
    drawCircle(Color(0x2EFFFFFF), r * 0.84f - 1.dp.toPx(), c, style = Stroke(0.7.dp.toPx()))
    drawCircle(hot ?: Color(0xFF07080A), r - 0.6.dp.toPx(), c, style = Stroke(1.2.dp.toPx()))
    val hole = r * 0.15f
    val at = c + Offset(0f, r * 0.36f)
    drawCircle(Color(0xFF07080A), hole, at)
    drawCircle(Color(0x40FFFFFF), hole, at, style = Stroke(0.8.dp.toPx()))
    drawText(
        text, if (metal || hot != null) Color(0xF0101214) else C.Text,
        Offset(c.x - text.size.width / 2f, c.y - r * 0.2f - text.size.height / 2f),
    )
}

/**
 * Груз [p] рисунком: каждый вид — своей стопкой, под ней сколько взять и что это. Читается, как
 * лежит на полу: «×4 пластик», а не строкой через точку с запятой.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PackArt(gear: Gear, p: Pack, small: Boolean = false) {
    val biggest = if (small) 50.dp else 72.dp
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(if (small) 14.dp else 18.dp, if (small) Alignment.Start else Alignment.CenterHorizontally),
        verticalArrangement = Arrangement.spacedBy(if (small) 8.dp else 14.dp),
    ) {
        p.plates.withIndex().filter { it.value > 0 }.sortedByDescending { gear.plates[it.index].weight }.forEach { (i, k) ->
            val plate = gear.plates[i]
            Tile(k, plate.material.orEmpty(), "$k× блин ${plate.label} ${plate.material.orEmpty()}".trim(), biggest) { PlateFaces(gear, i, k, biggest) }
        }
        p.handles.withIndex().filter { it.value > 0 }.forEach { (i, k) ->
            val h = gear.handles[i]
            Tile(k, "${h.name} ${kg(h.weight)} кг", "$k× ${h.name}", biggest) {
                DumbbellArt(gear, Dumbbell(i, List(gear.plates.size) { 0 }), Modifier.size(biggest * 1.7f, biggest * 0.7f))
            }
        }
        p.loose.withIndex().filter { it.value > 0 }.forEach { (i, k) ->
            val l = gear.loose[i]
            Tile(k, l.name, "$k× ${l.name}", biggest) { Loose(kg(l.weight), l.name.startsWith("бут"), k, biggest) }
        }
    }
}

@Composable
private fun Tile(count: Int, name: String, label: String, height: Dp, art: @Composable () -> Unit) {
    Column(Modifier.clearAndSetSemantics { contentDescription = label }, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.height(height), contentAlignment = Alignment.Center) { art() }
        Txt("×$count", ts(18.sp, C.Lime, FontWeight.Bold))
        if (name.isNotEmpty()) Txt(name, T.small, Modifier.widthIn(max = height * 1.7f), TextAlign.Center, maxLines = 2)
    }
}

/** Груз без посадки: бутылка воды, прочее — гирькой; на боку вес штуки. */
@Composable
private fun Loose(weight: String, bottle: Boolean, count: Int, height: Dp) {
    val w = height * if (bottle) 0.42f else 0.72f
    val step = w * if (bottle) 0.55f else 0.25f
    val text = rememberTextMeasurer().measure(weight, ts((height.value * 0.19f).sp, weight = FontWeight.Bold))
    Canvas(Modifier.size(w + step * (count - 1), height)) {
        val pw = w.toPx()
        val h = size.height
        for (k in count - 1 downTo 0) {
            val x = k * step.toPx()
            if (bottle) {
                drawRoundRect(C.Lime, Offset(x + pw * 0.33f, 0f), Size(pw * 0.34f, h * 0.09f), CornerRadius(1.5.dp.toPx()))
                val body = Path().apply {
                    moveTo(x + pw * 0.36f, h * 0.1f)
                    lineTo(x + pw * 0.64f, h * 0.1f)
                    cubicTo(x + pw * 0.66f, h * 0.24f, x + pw, h * 0.22f, x + pw, h * 0.38f)
                    lineTo(x + pw, h * 0.95f)
                    quadraticTo(x + pw, h, x + pw * 0.88f, h)
                    lineTo(x + pw * 0.12f, h)
                    quadraticTo(x, h, x, h * 0.95f)
                    lineTo(x, h * 0.38f)
                    cubicTo(x, h * 0.22f, x + pw * 0.34f, h * 0.24f, x + pw * 0.36f, h * 0.1f)
                    close()
                }
                drawPath(body, Brush.horizontalGradient(listOf(Color(0xFF2C5F80), Color(0xFF8CC4E4), Color(0xFF417A9E), Color(0xFF234C68)), x, x + pw))
                drawRect(Color(0xE6E8EEF2), Offset(x, h * 0.48f), Size(pw, h * 0.28f))
                drawPath(body, Color(0xFF07080A), style = Stroke(1.dp.toPx()))
                if (k == 0) drawText(text, Color(0xF0101214), Offset(x + pw / 2 - text.size.width / 2f, h * 0.62f - text.size.height / 2f))
            } else {
                val r = pw / 2
                val c = Offset(x + r, h - r)
                drawCircle(steel(0f, h * 0.6f), r * 0.55f, Offset(c.x, h - 2 * r), style = Stroke(r * 0.24f))
                drawCircle(Brush.verticalGradient(*ironStops.toTypedArray(), startY = c.y - r, endY = c.y + r * 1.4f), r, c)
                drawCircle(Color(0xFF07080A), r, c, style = Stroke(1.dp.toPx()))
                if (k == 0) drawText(text, C.Text, c - Offset(text.size.width / 2f, text.size.height / 2f))
            }
        }
    }
}

/**
 * Блины одной стороны по порядку от рукояти; [hot] — снять или надеть, цветом подсветки на гантели.
 * [title] — подпись рядом, [label] — целиком, для диктора и тестов.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SidePlates(gear: Gear, side: List<Int>, title: String, label: String = title, hot: Color? = null, modifier: Modifier = Modifier) {
    val order = side.withIndex().filter { it.value > 0 }.sortedByDescending { gear.plates[it.index].weight }.flatMap { (t, k) -> List(k) { t } }
    Row(
        modifier.clearAndSetSemantics { contentDescription = "$label: ${gear.sideText(side)}" },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Txt(if (order.isEmpty()) "Без блинов" else title, if (hot == null) T.meta else ts(16.sp, hot, FontWeight.SemiBold), if (hot == null) Modifier.widthIn(max = 86.dp) else Modifier.width(64.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            order.forEach { PlateFaces(gear, it, 1, 48.dp, hot) }
        }
    }
}
