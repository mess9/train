package train.app

import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import train.core.BlockRole
import train.core.Rating

// Столбики подходов

/** Столбик: доля высоты и цвет. [ring] — текущий подход: контур вместо заливки, [cap] — рекорд. */
data class SetBar(val share: Float, val color: Color, val ring: Boolean = false, val cap: Boolean = false, val rating: Rating? = null)

fun Rating?.barColor() = this?.color() ?: C.Done

/** Цвет столбиков плана: приглушённый цвет блока. */
fun BlockRole.barColor() = when (this) {
    BlockRole.WARMUP -> Color(0xFF4B6852)
    BlockRole.MAIN -> Color(0xFF465B78)
    BlockRole.COOLDOWN -> Color(0xFF76593F)
}

/**
 * Раскладка столбиков по холсту: между группами [groups] — просвет пошире, подходов много —
 * просветы ужимаются раньше столбиков, мало — столбики не расползаются в плиты, а прижимаются к
 * началу или, при [end], к концу. Возвращает правый край последнего.
 */
internal inline fun DrawScope.eachBar(
    groups: List<List<SetBar>>, gap: Dp = 2.dp, end: Boolean = false,
    draw: (index: Int, bar: SetBar, box: Rect, corner: CornerRadius) -> Unit,
): Float {
    val bars = groups.filter { it.isNotEmpty() }
    val n = bars.sumOf { it.size }
    if (n == 0) return 0f
    val step = minOf(gap.toPx(), size.width / n * 0.3f)
    val between = minOf(4.dp.toPx() + step, size.width / n)
    val gaps = step * (n - bars.size) + between * (bars.size - 1)
    val w = minOf((size.width - gaps) / n, 28.dp.toPx(), size.height * 0.6f)
    val corner = CornerRadius(minOf(2.dp.toPx(), w / 2))
    var x = if (end) size.width - gaps - w * n else 0f
    var index = 0
    bars.forEach { group ->
        group.forEach { bar ->
            draw(index++, bar, Rect(x, size.height * (1f - bar.share.coerceIn(0.08f, 1f)), x + w, size.height), corner)
            x += w + step
        }
        x += between - step
    }
    return x - between
}

/**
 * Подходы столбиками, размер задаёт [modifier]. [flash] — вспышка столбика по его номеру, 0…1:
 * подход только что оценён.
 */
@Composable
internal fun SetBars(groups: List<List<SetBar>>, modifier: Modifier = Modifier, end: Boolean = false, flash: ((Int) -> Float)? = null) {
    Spacer(modifier.drawBehind {
        eachBar(groups, end = end) { i, b, box, corner ->
            val hit = flash?.invoke(i) ?: 0f
            val h = box.height * (1f - hit * 0.75f)
            val at = Offset(box.left, size.height - h)
            if (b.ring) {
                val s = 1.5.dp.toPx()
                drawRoundRect(b.color, at + Offset(s / 2, s / 2), Size(box.width - s, h - s), corner, Stroke(s))
            } else {
                drawRoundRect(lerp(b.color, Color.White, hit * 0.45f), at, Size(box.width, h), corner)
                if (b.cap) drawRect(C.Silver, at, Size(box.width, minOf(5.dp.toPx(), size.height * 0.16f)))
            }
        }
    })
}

/** Доля от максимума → высота: сила неизвестна — средний столбик, а не пустое место. */
fun Double?.barShare() = this?.toFloat() ?: 0.6f
