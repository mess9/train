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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RadialGradientShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.delay
import train.core.BlockRole
import train.core.Rating

// Материал экранов: гладкий фон, тактильные кнопки, утопленные поля, металл, столбики подходов

/** Два мягких пятна фона: у верхнего левого края и у нижнего правого. */
data class Glow(val top: Color, val bottom: Color)

fun glow(s: Screen): Glow = when (s) {
    Screen.Workout -> Glow(Color(0xFF1F3044), Color(0xFF2A2433))
    Screen.History, is Screen.HistoryDetail, is Screen.Exercise -> Glow(Color(0xFF2B2838), Color(0xFF1C2C2C))
    Screen.Finish -> Glow(Color(0xFF33331F), Color(0xFF1F3044))
    Screen.Measurements -> Glow(Color(0xFF1C3233), Color(0xFF1A2433))
    else -> Glow(Color(0xFF26331F), Color(0xFF1A2433))
}

/** Готовые фоны: видов пять, при смене размера окна прежние не нужны. */
private val backgrounds = mutableMapOf<Glow, ImageBitmap>()

/**
 * Фон экрана — готовая картинка, точка на 1 dp: холст перерисовывается целиком на каждый кадр
 * (секундомер, полоса отдыха), и градиенты на весь экран вдвое снижали частоту кадров, а картинка
 * пиксель в пиксель рисуется четверть секунды — заметно на каждом переходе. Растягивать можно
 * только гладкое: шум крупнее одной ступени яркости виден на телефоне квадратами.
 */
fun Modifier.screenBackground(glow: Glow): Modifier = drawWithCache {
    val w = ceil(size.width / density).toInt().coerceAtLeast(1)
    val h = ceil(size.height / density).toInt().coerceAtLeast(1)
    if (backgrounds.values.any { it.width != w || it.height != h }) backgrounds.clear()
    val image = backgrounds.getOrPut(glow) {
        ImageBitmap(w, h).also { image ->
            CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(image), Size(w.toFloat(), h.toFloat())) {
                drawRect(C.Bg)
                spot(glow.top, Offset(w * 0.15f, 0f), w * 1.25f, 460f)
                spot(glow.bottom, Offset(w.toFloat(), h.toFloat()), w * 1.15f, 420f)
            }
        }
    }
    val target = IntSize(ceil(size.width).toInt(), ceil(size.height).toInt())
    onDrawBehind { drawImage(image, dstSize = target, filterQuality = FilterQuality.Low) }
}

/** Плавный спад: у линейного видна граница пятна — глаз цепляется за излом яркости. */
private val falloff = List(17) { i ->
    val x = i / 16f
    x to 1 - x * x * (3 - 2 * x)
}

/**
 * Эллипс, гаснущий к краю: круглый градиент, растянутый по осям. Ступени тёмного градиента
 * прячет дизеринг Skia — шум в одну ступень яркости, глазом не различимый.
 */
private fun DrawScope.spot(color: Color, center: Offset, rx: Float, ry: Float) = drawIntoCanvas { canvas ->
    val paint = Paint().apply {
        dither()
        shader = RadialGradientShader(Offset.Zero, 1f, falloff.map { color.copy(alpha = it.second) }, falloff.map { it.first })
    }
    canvas.save()
    canvas.translate(center.x, center.y)
    canvas.scale(rx, ry)
    canvas.drawRect(-center.x / rx, -center.y / ry, (size.width - center.x) / rx, (size.height - center.y) / ry, paint)
    canvas.restore()
}

/**
 * Кнопка из материала: светлая кромка, блик сверху, еле заметная тень; под пальцем проседает
 * на 1 dp. Отклик пальцу ([Haptic.Tick]) — как у [tap]. [held] — залипла: утоплена, пока включена.
 */
@Composable
fun Modifier.tactile(base: Color, radius: Dp = 8.dp, enabled: Boolean = true, held: Boolean = false,
    source: MutableInteractionSource = remember { MutableInteractionSource() }, onClick: () -> Unit,
): Modifier {
    val touched by source.collectIsPressedAsState()
    val pressed = touched || held
    val shape = RoundedCornerShape(radius)
    return this
        .offset { IntOffset(0, if (held) 2.dp.roundToPx() else if (pressed) 1.dp.roundToPx() else 0) }
        .drawBehind {
            if (!pressed && enabled) {
                drawRoundRect(Color(0x55000000), Offset(0f, 1.5.dp.toPx()), size, CornerRadius(radius.toPx()))
            }
        }
        .clip(shape)
        .drawBehind {
            face(base, radius.toPx(), pressed)
            // Края гнезда отбрасывают тень на утопленную кнопку
            if (held) {
                drawRect(Brush.verticalGradient(listOf(Color(0x8C000000), Color.Transparent), 0f, 9.dp.toPx()), size = Size(size.width, 9.dp.toPx()))
                drawRoundRect(Color(0x73000000), cornerRadius = CornerRadius(radius.toPx()), style = Stroke(3.dp.toPx()))
            }
        }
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

/**
 * Насечка — косая сетка, как на грифе: тёмная бороздка и светлая грань. Только там, где нет текста:
 * [clear] — доля ширины от края, к которой сетка сходит на нет; 0 — ровная по всей площади.
 */
fun Modifier.knurled(step: Dp = 9.dp, clear: Float = 0.24f): Modifier = drawWithCache {
    val s = step.toPx()
    val w = 0.8.dp.toPx()
    val lines = Path().apply {
        var x = -size.height
        while (x < size.width) {
            moveTo(x, 0f); lineTo(x + size.height, size.height)
            moveTo(x + size.height, 0f); lineTo(x, size.height)
            x += s
        }
    }
    fun ink(c: Color) = if (clear <= 0f) SolidColor(c) else Brush.horizontalGradient(
        0f to c, clear to Color.Transparent, 1 - clear to Color.Transparent, 1f to c,
    )
    val groove = ink(Color(0x73000000))
    val edge = ink(Color(0x1FFFFFFF))
    // Сотня косых линий на каждый кадр маятника роняла частоту: сетка рисуется раз, дальше — картинка
    val image = ImageBitmap(ceil(size.width).toInt().coerceAtLeast(1), ceil(size.height).toInt().coerceAtLeast(1))
    CanvasDrawScope().draw(this, layoutDirection, Canvas(image), size) {
        translate(0f, w) { drawPath(lines, edge, style = Stroke(w)) }
        drawPath(lines, groove, style = Stroke(w))
    }
    // Кистью, а не drawImage: в вебе тот грузит картинку в видеокарту заново на каждый кадр
    val brush = ShaderBrush(ImageShader(image))
    onDrawBehind { drawRect(brush) }
}

/** Пустое место: данных ещё нет. Утопленная плашка с насечкой по краям. */
@Composable
fun Blank(text: String, modifier: Modifier = Modifier) = Box(
    modifier.fillMaxWidth().heightIn(min = 72.dp).recessed(radius = 12.dp).knurled(clear = 0.2f).padding(horizontal = 56.dp, vertical = 14.dp),
    contentAlignment = Alignment.Center,
) { Txt(text, T.meta.copy(textAlign = TextAlign.Center)) }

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

private const val RIM_TURN_MS = 12_000L

/**
 * Живая кромка текущего упражнения: блик медленно обходит карточку, будто вокруг ведут лампой.
 * Экран на тренировке горит часами, поэтому кадров около 15 в секунду: на такой скорости
 * разницы не видно, а каждая перерисовка — это весь холст, то есть батарея. Свёрнутое приложение кадров не получает и стоит.
 */
@Composable
fun Modifier.livingRim(radius: Dp, width: Dp = 1.75.dp, opacity: () -> Float = { 1f }): Modifier {
    var turn by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        if (reducedMotion()) return@LaunchedEffect
        val start = withFrameMillis { it }
        while (true) {
            delay(60)
            withFrameMillis { turn = (it - start) % RIM_TURN_MS / RIM_TURN_MS.toFloat() }
        }
    }
    return drawWithContent {
        drawContent()
        val w = width.toPx()
        // Тягуче: у углов блик задерживается, вдоль сторон проходит чуть быстрее
        val angle = 125f + 360f * turn + 14f * sin(4 * PI.toFloat() * turn)
        drawRoundRect(
            metal(angle, *livingStops), Offset(w / 2, w / 2), Size(size.width - w, size.height - w),
            CornerRadius(radius.toPx() - w / 2), style = Stroke(w), alpha = opacity(),
        )
    }
}

private val livingStops = arrayOf(
    0f to Color(0xFFF4F6F8), 0.14f to Color(0xFFB4BAC2), 0.34f to Color(0xFF565D66), 0.55f to Color(0xFF33383F),
    0.76f to Color(0xFF59606A), 0.92f to Color(0xFFA4ABB4), 1f to Color(0xFF7B828B),
)

/** Цифры и заголовки с серебряным отливом. */
fun TextStyle.silver(from: Color = Color.White, to: Color = Color(0xFF8B939D)): TextStyle =
    copy(brush = metal(175f, 0f to from, 0.25f to from, 0.85f to to, 1f to to))

private val slab = metal(165f, 0f to Color(0xFF2B3037), 0.45f to Color(0xFF14171B), 1f to Color(0xFF1C2025))
private val slabGlints = metal(
    112f, 0f to Color.Transparent, 0.18f to Color.Transparent, 0.3f to Color(0x14FFFFFF), 0.34f to Color(0x06FFFFFF), 0.35f to Color.Transparent,
    0.66f to Color.Transparent, 0.76f to Color(0x0CFFFFFF), 0.77f to Color.Transparent, 1f to Color.Transparent,
)

/** Плита под гантелью: тёмная сталь с серебряной кромкой. */
fun Modifier.steelSlab(radius: Dp = 14.dp): Modifier =
    clip(RoundedCornerShape(radius)).background(slab).background(slabGlints).metalRim(radius)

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
            Brush.radialGradient(0.22f to Color(0x00080A0C), 0.55f to Color(0x59080A0C), 0.8f to Color(0xB8080A0C), 1f to Color(0xF2080A0C), center = Offset.Zero, radius = 1f),
            Offset(-center.x / rx, -center.y / ry), Size(size.width / rx, size.height / ry),
        )
    }
}

// Столбики подходов

/** Столбик: доля высоты и цвет. [ring] — текущий подход: контур вместо заливки, [cap] — рекорд. */
data class SetBar(val share: Float, val color: Color, val ring: Boolean = false, val cap: Boolean = false, val rating: Rating? = null, val flash: (() -> Float)? = null)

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
internal fun SetBars(groups: List<List<SetBar>>, modifier: Modifier = Modifier, gap: Dp = 2.dp, end: Boolean = false, motion: FinishMotion? = null) {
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
        var index = 0
        var kick = 0f
        bars.forEach { g ->
            g.forEach { b ->
                val flash = b.flash?.invoke() ?: 0f
                val h = size.height * b.share.coerceIn(0.08f, 1f) * (1f - flash * 0.75f)
                val at = Offset(x, size.height - h)
                if (motion != null) {
                    val age = motion.age(index++)
                    val force = when (b.rating) {
                        Rating.EASY -> 0.25f
                        Rating.HARD -> 1f
                        else -> 0.55f
                    }
                    if (age in 0f..168f && b.rating == Rating.HARD) {
                        val t = age / 168f
                        val offset = kotlin.math.sin(t * 12f) * (1 - t) * 3.5.dp.toPx()
                        if (kotlin.math.abs(offset) > kotlin.math.abs(kick)) kick = offset
                    }
                    strike(b, at, w, h, r, age, force)
                } else if (b.ring) {
                    val s = 1.5.dp.toPx()
                    drawRoundRect(b.color, at + Offset(s / 2, s / 2), Size(w - s, h - s), r, Stroke(s))
                } else {
                    val color = if (flash > 0f) lerp(b.color, Color.White, flash * 0.45f) else b.color
                    drawRoundRect(color, at, Size(w, h), r)
                    if (b.cap) drawRect(C.Silver, at, Size(w, minOf(5.dp.toPx(), size.height * 0.16f)))
                }
                x += w + step
            }
            x += between - step
        }
        if (motion != null) {
            val y = size.height + 1.dp.toPx() + kick
            drawLine(C.Muted, Offset(0f, y), Offset(x - between, y), 1.dp.toPx())
        }
    })
}

/** Доля от максимума → высота: сила неизвестна — средний столбик, а не пустое место. */
fun Double?.barShare() = this?.toFloat() ?: 0.6f

/** Столбик выезжает из-за основания, задерживается наверху и оседает на металл. */
private fun DrawScope.strike(b: SetBar, at: Offset, w: Float, h: Float, r: CornerRadius, age: Float, force: Float) {
    if (age <= -b.wind) return
    val t = (1f + age / b.wind).coerceIn(0f, 1f)
    val lift = minOf(force * 16.dp.toPx(), at.y + 8.dp.toPx())
    val fall = 0.51f + 0.26f * force
    val offset = when {
        t < 0.57f -> {
            val u = 1 - t / 0.57f
            (h + lift) * u * u * u - lift
        }
        t < fall -> -lift
        age < 0f -> {
            val u = (t - fall) / (1 - fall)
            lift * (u * u - 1)
        }
        age < 120f -> -force * 2.2.dp.toPx() * kotlin.math.abs(kotlin.math.sin(age / 120f * 6.28f)) * (1 - age / 120f)
        else -> 0f
    }
    val pos = Offset(at.x, at.y + offset)
    val visible = minOf(h, size.height - pos.y).coerceAtLeast(0f)
    val glow = if (age < 0f) 0f else force * (1 - age / 210f).coerceAtLeast(0f)
    drawRoundRect(lerp(b.color, Color.White, glow * 0.65f), pos, Size(w, visible), r)
    if (b.cap) drawRect(C.Silver, pos, Size(w, minOf(5.dp.toPx(), visible)))
    if (glow > 0f) drawRect(Color.White.copy(alpha = glow), Offset(at.x, size.height - 2.dp.toPx()), Size(w, 2.dp.toPx()))
}
