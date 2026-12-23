package train.app

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.LinearGradientShader
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random
import kotlinx.coroutines.delay
import train.core.BlockRole
import train.core.Rating

// Материал экранов: фон с зерном, тактильные кнопки, утопленные поля, металл, столбики подходов

/** Два мягких пятна фона: у верхнего левого края и у нижнего правого. */
data class Glow(val top: Color, val bottom: Color)

fun glow(s: Screen): Glow = when (s) {
    Screen.Workout -> Glow(Color(0xFF1F3044), Color(0xFF2A2433))
    Screen.History, is Screen.HistoryDetail, is Screen.Exercise -> Glow(Color(0xFF2B2838), Color(0xFF1C2C2C))
    Screen.Finish -> Glow(Color(0xFF33331F), Color(0xFF1F3044))
    Screen.Measurements -> Glow(Color(0xFF1C3233), Color(0xFF1A2433))
    else -> Glow(Color(0xFF26331F), Color(0xFF1A2433))
}

private const val GRAIN = 128

/** Плитка шума: чёрные и белые точки не плотнее 3 % — прячет ступени градиента. */
private val grain: ImageBitmap by lazy {
    ImageBitmap(GRAIN, GRAIN).also { tile ->
        val canvas = Canvas(tile)
        val paint = Paint()
        val random = Random(7)
        for (y in 0 until GRAIN) for (x in 0 until GRAIN) {
            paint.color = (if (random.nextBoolean()) Color.White else Color.Black).copy(alpha = random.nextInt(8) / 255f)
            canvas.drawRect(x.toFloat(), y.toFloat(), x + 1f, y + 1f, paint)
        }
    }
}

/**
 * Фон экрана. Рисуется один раз в картинку, точка — 1 dp: холст перерисовывается целиком на каждый
 * кадр (секундомер, полоса отдыха), и градиенты с шумом на весь экран вдвое снижали частоту кадров.
 */
fun Modifier.screenBackground(glow: Glow): Modifier = drawWithCache {
    val w = ceil(size.width / density).toInt().coerceAtLeast(1)
    val h = ceil(size.height / density).toInt().coerceAtLeast(1)
    val area = Size(w.toFloat(), h.toFloat())
    val image = ImageBitmap(w, h)
    CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(image), area) {
        drawRect(C.Bg)
        spot(glow.top, Offset(w * 0.15f, 0f), w * 1.2f, 420f)
        spot(glow.bottom, Offset(area.width, area.height), w * 1.1f, 380f)
        drawRect(ShaderBrush(ImageShader(grain, TileMode.Repeated, TileMode.Repeated)))
    }
    onDrawBehind {
        scale(density, Offset.Zero) { drawImage(image, filterQuality = FilterQuality.None) }
    }
}

/** Эллипс, гаснущий к краю: круглый градиент, растянутый по осям. */
private fun DrawScope.spot(color: Color, center: Offset, rx: Float, ry: Float) {
    withTransform({
        translate(center.x, center.y)
        scale(rx, ry, Offset.Zero)
    }) {
        drawRect(
            Brush.radialGradient(listOf(color, color.copy(alpha = 0f)), Offset.Zero, 1f),
            Offset(-center.x / rx, -center.y / ry), Size(size.width / rx, size.height / ry),
        )
    }
}

/**
 * Кнопка из материала: светлая кромка, блик сверху, еле заметная тень; под пальцем проседает
 * на 1 dp. Отклик пальцу ([Haptic.Tick]) — как у [tap].
 */
@Composable
fun Modifier.tactile(base: Color, radius: Dp = 8.dp, enabled: Boolean = true, onClick: () -> Unit): Modifier {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val shape = RoundedCornerShape(radius)
    return this
        .offset { IntOffset(0, if (pressed) 1.dp.roundToPx() else 0) }
        .drawBehind {
            if (!pressed && enabled) {
                drawRoundRect(Color(0x55000000), Offset(0f, 1.5.dp.toPx()), size, CornerRadius(radius.toPx()))
            }
        }
        .clip(shape)
        .drawBehind { face(base, radius.toPx(), pressed) }
        .clickable(source, indication = null, enabled = enabled) {
            haptic(Haptic.Tick)
            onClick()
        }
}

private fun DrawScope.face(base: Color, r: Float, pressed: Boolean) {
    val px = 1.dp.toPx()
    val edge = lerp(base, Color.White, 0.16f)
    drawRoundRect(
        Brush.verticalGradient(0f to edge, 0.75f to edge, 1f to lerp(base, Color.Black, 0.18f)),
        cornerRadius = CornerRadius(r),
    )
    val top = if (pressed) lerp(base, Color.Black, 0.16f) else lerp(base, Color.White, 0.05f)
    val inner = Size(size.width - 2 * px, size.height - 2 * px)
    drawRoundRect(Brush.verticalGradient(listOf(top, lerp(base, Color.Black, 0.09f))), Offset(px, px), inner, CornerRadius((r - px).coerceAtLeast(0f)))
    if (!pressed) drawLine(Color(0x0DFFFFFF), Offset(r, px * 1.5f), Offset(size.width - r, px * 1.5f), px)
}

/** Поле, утопленное в карточку: тень под верхней кромкой и тонкий контур. */
fun Modifier.recessed(bg: Color = C.Well, radius: Dp = 8.dp): Modifier = clip(RoundedCornerShape(radius)).background(bg).drawBehind {
    drawRect(Brush.verticalGradient(listOf(Color(0x80000000), Color.Transparent), 0f, 4.dp.toPx()), size = Size(size.width, 4.dp.toPx()))
    val px = 1.dp.toPx()
    drawRoundRect(Color(0x14FFFFFF), Offset(px / 2, px / 2), Size(size.width - px, size.height - px), CornerRadius(radius.toPx() - px / 2), style = Stroke(px))
}

// Металл — акцент: не больше двух-трёх на экран, на кнопках его нет

/** Линейный градиент под углом CSS: линия через центр, концы — на углах прямоугольника. */
fun metal(angle: Float, vararg stops: Pair<Float, Color>): Brush = object : ShaderBrush() {
    override fun createShader(size: Size) = angle.toRadians().let { a ->
        val dx = sin(a)
        val dy = -cos(a)
        val half = (abs(size.width * dx) + abs(size.height * dy)) / 2
        val c = Offset(size.width / 2, size.height / 2)
        LinearGradientShader(
            Offset(c.x - dx * half, c.y - dy * half), Offset(c.x + dx * half, c.y + dy * half),
            stops.map { it.second }, stops.map { it.first },
        )
    }
}

private fun Float.toRadians() = this * PI.toFloat() / 180f

private val rim = metal(
    125f, 0f to Color(0xFFE8EBEE), 0.2f to Color(0xFF6B727B), 0.42f to Color(0xFF33383F),
    0.6f to Color(0xFF3A4047), 0.8f to Color(0xFFA4ABB4), 1f to Color(0xFF4A5058),
)

/** Серебряная кромка: сегодняшнее, текущее, рекордное. */
fun Modifier.metalRim(radius: Dp, brush: Brush = rim): Modifier = drawWithContent {
    drawContent()
    val px = 1.dp.toPx()
    drawRoundRect(brush, Offset(px / 2, px / 2), Size(size.width - px, size.height - px), CornerRadius(radius.toPx() - px / 2), style = Stroke(px))
}

/** Цифры и заголовки с серебряным отливом. */
fun TextStyle.silver(from: Color = Color.White, to: Color = Color(0xFF8B939D)): TextStyle =
    copy(brush = metal(175f, 0f to from, 0.25f to from, 0.85f to to, 1f to to))

private val plate = metal(160f, 0f to Color(0xFF2A2E34), 1f to Color(0xFF0B0C0E))
private val glint = metal(
    112f, 0f to Color.Transparent, 0.4f to Color.Transparent, 0.5f to Color(0x1CFFFFFF), 0.6f to Color.Transparent, 1f to Color.Transparent,
)

/** Плашка «рекорд» — на тренировке и в истории. */
@Composable
fun RecordPlate(modifier: Modifier = Modifier) {
    Txt(
        "рекорд", ts(13.sp, weight = FontWeight.SemiBold).silver(to = Color(0xFFA5ADB6)),
        modifier.clip(RoundedCornerShape(6.dp)).background(plate).background(glint).metalRim(6.dp).padding(horizontal = 7.dp, vertical = 1.dp),
    )
}

private val recordEdge = metal(
    125f, 0f to Color(0xFFF4F6F8), 0.22f to Color(0xFF5C636C), 0.45f to Color(0xFF2E3238), 0.7f to Color(0xFFAAB1BA), 1f to Color(0xFF4A5058),
)
private val recordBody = metal(160f, 0f to Color(0xFF1D2024), 0.55f to Color(0xFF08090A), 1f to Color(0xFF141619))
private val recordGlints = metal(
    112f, 0f to Color.Transparent, 0.14f to Color.Transparent, 0.21f to Color(0x12FFFFFF), 0.25f to Color(0x05FFFFFF), 0.26f to Color.Transparent,
    0.62f to Color.Transparent, 0.7f to Color(0x0BFFFFFF), 0.71f to Color.Transparent, 1f to Color.Transparent,
)
private val sweepBand = metal(112f, 0f to Color.Transparent, 0.42f to Color.Transparent, 0.5f to Color(0x2BFFFFFF), 0.58f to Color.Transparent, 1f to Color.Transparent)

/** Карточка рекордов: чёрный металл, серебряная кромка и один проблеск при открытии. */
@Composable
fun RecordSurface(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val sweep = remember { Animatable(0f) }
    // Проблеск — один раз за тренировку: возврат на экран и поворот его не повторяют
    var played by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (played || reducedMotion()) return@LaunchedEffect
        delay(500)
        played = true
        sweep.animateTo(1f, tween(1600, easing = LinearOutSlowInEasing))
    }
    val shape = RoundedCornerShape(18.dp)
    Box(
        modifier.shadow(6.dp, shape).clip(shape).background(recordBody).background(recordGlints).drawWithContent {
            drawContent()
            val x = sweep.value
            if (x > 0f && x < 1f) translate(left = size.width * (2 * x - 1)) { drawRect(sweepBand) }
        }.metalRim(18.dp, recordEdge),
    ) { content() }
}

/** Затемнение к углам превью фото — снимок тише соседнего текста. */
fun Modifier.vignette(): Modifier = drawWithContent {
    drawContent()
    // Радиусы — с запасом 1,15: у последней остановки градиента темнота ещё нарастает
    val rx = size.width * 0.75f * 1.15f
    val ry = size.height * 0.68f * 1.15f
    val center = Offset(size.width / 2, size.height * 0.44f)
    withTransform({
        translate(center.x, center.y)
        scale(rx, ry, Offset.Zero)
    }) {
        drawRect(
            Brush.radialGradient(0.39f to Color(0x00080A0C), 1f to Color(0xC7080A0C), center = Offset.Zero, radius = 1f),
            Offset(-center.x / rx, -center.y / ry), Size(size.width / rx, size.height / ry),
        )
    }
}

// Столбики подходов

/** Столбик: доля высоты и цвет. [ring] — текущий подход: контур вместо заливки, [cap] — рекорд. */
data class SetBar(val share: Float, val color: Color, val ring: Boolean = false, val cap: Boolean = false)

fun Rating?.barColor() = this?.color() ?: C.Done

/** Цвет столбиков плана: приглушённый цвет блока. */
fun BlockRole.barColor() = when (this) {
    BlockRole.WARMUP -> Color(0xFF4B6852)
    BlockRole.MAIN -> Color(0xFF465B78)
    BlockRole.COOLDOWN -> Color(0xFF76593F)
}

/**
 * Подходы столбиками; между группами [groups] — просвет. Размер задаёт [modifier]; подходов
 * мало — столбики не расползаются в плиты, а прижимаются к началу или, при [end], к концу.
 */
@Composable
fun SetBars(groups: List<List<SetBar>>, modifier: Modifier = Modifier, gap: Dp = 2.dp, end: Boolean = false) {
    Spacer(modifier.drawBehind {
        val bars = groups.filter { it.isNotEmpty() }
        val n = bars.sumOf { it.size }
        if (n == 0) return@drawBehind
        // Подходов много, а место одно: просветы ужимаются раньше столбиков
        val split = 4.dp.toPx()
        val step = minOf(gap.toPx(), size.width / n * 0.3f)
        val between = minOf(split + step, size.width / n)
        val gaps = step * (n - bars.size) + between * (bars.size - 1)
        val w = minOf((size.width - gaps) / n, 28.dp.toPx(), size.height * 0.6f)
        val r = CornerRadius(minOf(2.dp.toPx(), w / 2))
        var x = if (end) size.width - gaps - w * n else 0f
        bars.forEach { g ->
            g.forEach { b ->
                val h = size.height * b.share.coerceIn(0.08f, 1f)
                val at = Offset(x, size.height - h)
                if (b.ring) {
                    val s = 1.5.dp.toPx()
                    drawRoundRect(b.color, at + Offset(s / 2, s / 2), Size(w - s, h - s), r, Stroke(s))
                } else {
                    drawRoundRect(b.color, at, Size(w, h), r)
                    if (b.cap) drawRect(C.Silver, at, Size(w, minOf(5.dp.toPx(), size.height * 0.16f)))
                }
                x += w + step
            }
            x += between - step
        }
    })
}

/** Доля от максимума → высота: сила неизвестна — средний столбик, а не пустое место. */
fun Double?.barShare() = this?.toFloat() ?: 0.6f
