package train.app

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.draw.DrawResult
import androidx.compose.ui.draw.CacheDrawScope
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
import androidx.compose.ui.graphics.graphicsLayer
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

// Материал экранов: гладкий фон, тактильные кнопки, утопленные поля, металл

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
fun Modifier.tactile(base: Color, radius: Dp = Round.S, enabled: Boolean = true, held: Boolean = false,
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
fun Modifier.recessed(bg: Color = C.Well, radius: Dp = Round.S): Modifier = clip(RoundedCornerShape(radius)).background(bg).drawBehind {
    drawRect(Brush.verticalGradient(listOf(C.Shade, Color.Transparent), 0f, 4.dp.toPx()), size = Size(size.width, 4.dp.toPx()))
    val px = 1.dp.toPx()
    drawRoundRect(C.Glare, Offset(px / 2, px / 2), Size(size.width - px, size.height - px), CornerRadius(radius.toPx() - px / 2), style = Stroke(px))
}

/**
 * Насечка — косая сетка, как на грифе: тёмная бороздка и светлая грань. Только там, где нет текста:
 * [clear] — доля ширины от края, к которой сетка сходит на нет; 0 — ровная по всей площади.
 */
fun Modifier.knurled(step: Dp = 9.dp, clear: Float = 0.24f): Modifier = drawWithCache(Knurl(step, clear))

/** Класс, а не лямбда: равные насечки равны, и картинка сетки переживает пересборку экрана — та бывает раз в секунду. */
private data class Knurl(val step: Dp, val clear: Float) : (CacheDrawScope) -> DrawResult {
    override fun invoke(scope: CacheDrawScope): DrawResult = with(scope) {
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
}

/** Пустое место: данных ещё нет. Утопленная плашка с насечкой по краям. */
@Composable
fun Blank(text: String, modifier: Modifier = Modifier) = Box(
    modifier.fillMaxWidth().heightIn(min = 72.dp).recessed(radius = Round.M).knurled(clear = 0.2f).padding(horizontal = 56.dp, vertical = 14.dp),
    contentAlignment = Alignment.Center,
) { Txt(text, T.meta.copy(textAlign = TextAlign.Center)) }

// Металл — акцент: не больше двух-трёх на экран. Из кнопок он только на «Завершить»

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

/** Серебро кромки: карточки, плиты, роза и силуэт тела. */
internal val silverStops = arrayOf(
    0f to Color(0xFFE8EBEE), 0.2f to Color(0xFF6B727B), 0.42f to Color(0xFF33383F),
    0.6f to Color(0xFF3A4047), 0.8f to Color(0xFFA4ABB4), 1f to Color(0xFF4A5058),
)
internal val rim = metal(125f, *silverStops)

/** Серебряная кромка: сегодняшнее, текущее, рекордное. */
fun Modifier.metalRim(radius: Dp): Modifier = drawWithContent {
    drawContent()
    val px = 1.dp.toPx()
    drawRoundRect(rim, Offset(px / 2, px / 2), Size(size.width - px, size.height - px), CornerRadius(radius.toPx() - px / 2), style = Stroke(px))
}

private const val RIM_TURN_MS = 12_000L

/**
 * Живая кромка текущего упражнения: блик медленно обходит карточку, будто вокруг ведут лампой.
 * Экран на тренировке горит часами, поэтому кадров около 15 в секунду: на такой скорости
 * разницы не видно, а каждая перерисовка — это весь холст, то есть батарея. Свёрнутое приложение кадров не получает и стоит.
 * [still] — блик замер, где был; дальше пойдёт с того же места.
 */
@Composable
fun Modifier.livingRim(radius: Dp, still: Boolean = false, width: Dp = 1.75.dp, opacity: () -> Float = { 1f }): Modifier {
    var turn by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(still) {
        if (still || reducedMotion()) return@LaunchedEffect
        val start = withFrameMillis { it } - (turn * RIM_TURN_MS).toLong()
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

/** Два металла: тёмная сталь — плита под гантелью и «Завершить», чёрная — рекорды. Блики общие. */
private val darkSteel = metal(165f, 0f to Color(0xFF2B3037), 0.45f to Color(0xFF14171B), 1f to Color(0xFF1C2025))
private val blackSteel = metal(160f, 0f to Color(0xFF1D2024), 0.55f to Color(0xFF08090A), 1f to Color(0xFF141619))
private val glints = metal(
    112f, 0f to Color.Transparent, 0.18f to Color.Transparent, 0.3f to C.Glare, 0.34f to Color(0x06FFFFFF), 0.35f to Color.Transparent,
    0.66f to Color.Transparent, 0.76f to Color(0x0CFFFFFF), 0.77f to Color.Transparent, 1f to Color.Transparent,
)

/** Плита: тёмная сталь с серебряной кромкой. */
fun Modifier.steelSlab(radius: Dp = Round.M): Modifier =
    clip(RoundedCornerShape(radius)).background(darkSteel).background(glints).metalRim(radius)

/**
 * Стальная кнопка для поступка, который закрывает дело: «Завершить». Пластина стоит в гнезде на
 * толстом ребре; под пальцем уходит в него до упора, темнеет и отпружинивает. Касание чуть
 * отдаётся в палец, срабатывание — тяжёлым ударом ([Haptic.Slam]).
 */
@Composable
fun SteelBtn(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val push = remember { Animatable(0f) }
    LaunchedEffect(pressed) {
        if (pressed) haptic(Haptic.Tick)
        when {
            reducedMotion() -> push.snapTo(if (pressed) 1f else 0f)
            pressed -> push.animateTo(1f, tween(60))
            else -> push.animateTo(0f, spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMedium))
        }
    }
    Box(
        modifier.drawBehind { steelKey(push.value) }.clickable(source, indication = null) {
            haptic(Haptic.Slam)
            onClick()
        }.padding(start = 14.dp, end = 14.dp, top = 9.dp, bottom = 12.dp),
        contentAlignment = Alignment.Center,
    ) { Txt(label, ts(14.sp, weight = FontWeight.Bold).silver(), Modifier.graphicsLayer { translationY = push.value * STEEL_TRAVEL.toPx() }) }
}

private val STEEL_TRAVEL = 3.dp

/** Пластина [SteelBtn]: [push] — 0 поднята, 1 до упора. */
private fun DrawScope.steelKey(push: Float) {
    val px = 1.dp.toPx()
    val travel = STEEL_TRAVEL.toPx()
    val r = Round.S.toPx()
    // Гнездо
    drawRoundRect(Color(0xFF07080A), cornerRadius = CornerRadius(r + 2 * px))
    drawRoundRect(C.Glare, Offset(px / 2, px / 2), Size(size.width - px, size.height - px), CornerRadius(r + 1.5f * px), style = Stroke(px))
    val plate = Size(size.width - 4 * px, size.height - 4 * px - travel)
    val at = Offset(2 * px, 2 * px + travel * push)
    val corner = CornerRadius(r)
    // Ребро пластины видно, пока она поднята
    drawRoundRect(Color(0xFF4A5058), Offset(at.x, 2 * px + travel), plate, corner)
    drawRoundRect(darkSteel, at, plate, corner)
    drawRoundRect(glints, at, plate, corner)
    drawRoundRect(Color.Black, at, plate, corner, alpha = 0.35f * push.coerceIn(0f, 1f))
    drawRoundRect(rim, at + Offset(px / 2, px / 2), Size(plate.width - px, plate.height - px), CornerRadius(r - px / 2), style = Stroke(px))
}

/** Плашка «рекорд» — на тренировке и в истории. */
@Composable
fun RecordPlate(modifier: Modifier = Modifier) {
    Txt(
        "рекорд", ts(13.sp, weight = FontWeight.SemiBold).silver(to = Color(0xFFA5ADB6)),
        modifier.clip(RoundedCornerShape(Round.S)).background(blackSteel).background(glints).metalRim(Round.S).padding(horizontal = 7.dp, vertical = 1.dp),
    )
}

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
    val shape = RoundedCornerShape(Round.L)
    Box(
        modifier.shadow(6.dp, shape).clip(shape).background(blackSteel).background(glints).drawWithContent {
            drawContent()
            val x = sweep.value
            if (x > 0f && x < 1f) translate(left = size.width * (2 * x - 1)) { drawRect(sweepBand) }
        }.metalRim(Round.L),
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
