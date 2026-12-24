package train.app

import androidx.compose.runtime.State

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt
import train.core.Dumbbell
import train.core.Gear
import train.core.Handle
import train.core.Pack
import train.core.assemble
import train.core.builds
import train.core.kg
import train.core.packText
import train.core.packRemaining
import train.core.plateName
import train.core.present
import train.core.roundWeight
import train.core.setup
import train.core.sideText
import train.core.weight
import train.core.weights
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.delay

// Гантельбилдер (ADR 0017): эквип из профиля, расчёт — core. Эквип правит тренер через CLI

/** Эквип из профиля, если в нём есть хоть один гриф в наличии. */
val AppState.gear: Gear? get() = cache.profile?.gear?.takeIf { it.present.isNotEmpty() }

/** Движение ползунка веса. */
private const val SWAP_MS = 150

/**
 * С чего открыть гантельбилдер: гриф [handle] из [Gear.handles], вес [weight], пара ли и груз —
 * сборка из плана или тренировки. [dumbbells] — те самые блины, что в плане: пока выбор не
 * тронут, рисуются они, а не своя сборка гантельбилдера.
 */
data class BuilderPreset(
    val handle: Int?,
    val weight: Double?,
    val pair: Boolean,
    val load: Double?,
    val dumbbells: List<Dumbbell> = emptyList(),
)

@Composable
fun DumbbellScreen(app: AppState) {
    val gear = app.gear
    // Открыли со сборкой из плана — с неё и начать; предустановка одноразовая
    val preset = remember { app.builderPreset }
    LaunchedEffect(Unit) { app.builderPreset = null }
    // Выбор переживает поворот экрана; ушёл с экрана — всё сначала
    var handle by rememberSaveable { mutableStateOf(preset?.handle?.let { h -> gear?.present?.indexOf(h)?.takeIf { it >= 0 } } ?: 0) }
    var picked by rememberSaveable { mutableStateOf(preset?.weight) }
    var pair by rememberSaveable { mutableStateOf(preset?.pair ?: false) }
    var load by rememberSaveable { mutableStateOf(preset?.load ?: 0.0) }
    var onlyLoad by rememberSaveable { mutableStateOf(preset?.weight == null && preset?.load != null) }
    Page {
        BackLink("Назад", app::back)
        Txt("Гантельбилдер", T.h1, Modifier.padding(top = 20.dp, bottom = 12.dp))
        if (gear == null) {
            Blank("Попроси тренера добавить грифы и блины с их весом и размерами.")
            return@Page
        }
        // Грифа нет в наличии (count 0) — его не выбрать и веса на нём не считаются
        val have = remember(gear) { gear.present }
        val hi = handle.coerceIn(have.indices)
        val h = have[hi]
        val two = pair && gear.handles[h].count >= 2
        Chips(listOf("Гантели", "Только груз"), if (onlyLoad) 1 else 0) { onlyLoad = it == 1 }
        Gap(8.dp)
        // Один вид грифа — выбирать нечего; один гриф — пары не будет
        if (!onlyLoad && have.size > 1) Chips(have.map { gear.handles[it].name.cap() }, hi) { handle = it }
        if (!onlyLoad && gear.handles[h].count >= 2) {
            Gap(8.dp)
            Chips(listOf("Гантель", "Пара"), if (two) 1 else 0) { pair = it == 1 }
        }
        // Веса, что собираются на этом грифе: для пары — только те, на которые хватит блинов на обе
        val ws = remember(gear, h, two, onlyLoad) {
            if (onlyLoad) emptyList() else gear.weights(h).map { it.first }.filter { w -> !two || gear.assemble(listOf(w, w), listOf(h, h)) != null }
        }
        if (!onlyLoad && ws.isEmpty()) {
            Txt("На этих грифах не собрать пару.", T.meta, Modifier.padding(top = 16.dp))
            return@Page
        }
        val w = if (onlyLoad) null else picked?.let { p -> ws.minBy { abs(it - p) } } ?: ws[ws.size / 2]
        val i = ws.indexOf(w)
        val pick = { k: Int -> if (k in ws.indices && k != i) { haptic(Haptic.Tick); picked = ws[k] } }
        val targets = if (w == null) emptyList() else List(if (two) 2 else 1) { w }
        val wl = load.takeIf { it > 0 }
        val got = remember(gear, h, w, two, wl) { gear.setup(targets, wl, List(targets.size) { h }) }
        // Сборка из плана — пока выбор тот же, что в плане
        val exact = preset?.dumbbells?.takeIf {
            it.size == targets.size && preset.handle == h && preset.weight == w && (preset.load ?: 0.0) == load
                && it.all { d -> d.handle == h && roundWeight(gear.weight(d)) == w }
                && (!two || it.distinct().size == 1)
        }
        // Старую неодинаковую предустановку тоже пересчитываем по правилу симметричной пары.
        val built = (exact ?: got?.dumbbells?.map { it.second }
            ?: gear.assemble(targets, List(targets.size) { h }).orEmpty().map { it.second })
            .sortedWith(compareByDescending<Dumbbell> { gear.weight(it) }.thenBy { it.side.joinToString() })
        val same = built.distinct().size == 1
        // Предустановка может отличаться от новой оптимальной сборки: груз берём после показанных блинов.
        val shownPack = remember(gear, built, wl) { wl?.let { gear.packRemaining(it, built) } }

        if (w != null) {
            Gap(16.dp)
            Column(Modifier.fillMaxWidth().steelSlab().padding(horizontal = 10.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                built.forEachIndexed { n, d ->
                    key(n) { DumbbellArt(gear, d, Modifier.fillMaxWidth().height(if (two) 112.dp else 158.dp), interactive = true) }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconBtn(Icon.Minus, { pick(i - 1) }, 52.dp, if (i > 0) C.Text else C.Dash, label = "Легче")
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Txt(kg(w), ts(48.sp, weight = FontWeight.Bold).silver())
                        Txt(if (two) " кг ×2" else " кг", ts(18.sp, C.Muted, FontWeight.Medium), Modifier.padding(bottom = 8.dp))
                    }
                }
                IconBtn(Icon.Plus, { pick(i + 1) }, 52.dp, if (i < ws.lastIndex) C.Text else C.Dash, label = "Тяжелее")
            }
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (same) Spec(gear, built[0], null)
                else built.forEachIndexed { n, d -> Spec(gear, d, if (n == 0) "первая" else "вторая") }
            }
            Gap(14.dp)
            WeightSlider(ws, i) { pick(it) }
        }

        Section("Утяжелитель")
        val most = remember(gear) { roundWeight(gear.total()) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBtn(Icon.Minus, { if (load > 0) load -= 0.5 }, color = if (load > 0) C.Text else C.Dash, label = "Утяжелитель легче")
            Txt(if (load > 0) "${kg(load)} кг" else "нет", ts(20.sp, weight = FontWeight.SemiBold), Modifier.widthIn(min = 72.dp), align = TextAlign.Center)
            IconBtn(Icon.Plus, { if (load < most) load += 0.5 }, color = if (load < most) C.Text else C.Dash, label = "Утяжелитель тяжелее")
        }
        if (wl != null) LoadText(gear, shownPack)

        Section("Оборудование")
        Surface(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                gear.handles.filter { it.count > 0 }.forEach { Line("${it.name.cap()} ×${it.count}", "${kg(it.weight)} кг · ${kg(it.sleeveMm)} мм на сторону") }
                gear.plates.forEachIndexed { k, p -> Line("Блин ${gear.plateName(k)} ×${p.count}", "${kg(p.weight)} кг · ${kg(p.thicknessMm)} мм") }
                gear.loose.forEach { Line("${it.name.cap()} ×${it.count}", "${kg(it.weight)} кг") }
            }
        }
    }
}

private fun String.cap() = replaceFirstChar { it.uppercase() }

/** Всё железо и бутылки вместе: больше груз не собрать. */
private fun Gear.total() =
    handles.sumOf { it.weight * it.count } + plates.sumOf { it.weight * it.count } + loose.sumOf { it.weight * it.count }

@Composable
private fun Chips(labels: List<String>, on: Int, onPick: (Int) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        labels.forEachIndexed { k, l -> Btn(l, { onPick(k) }, kind = if (k == on) Kind.ChipOn else Kind.Chip) }
    }
}

/** «фактически 16,55 · 2,5+2+1,5 на сторону»; [who] — какая из двух разных гантелей пары. */
@Composable
private fun Spec(gear: Gear, d: Dumbbell, who: String?) {
    val w = gear.weight(d)
    val side = gear.sideText(d.side) + if (d.plates > 0) " на сторону" else ""
    val fact = if (roundWeight(w) == w) null else "фактически ${kg(w)}"
    Txt(listOfNotNull(who, fact, side).joinToString(" · "), T.meta, align = TextAlign.Center)
}

@Composable
private fun LoadText(gear: Gear, p: Pack?) {
    Txt(
        p?.let { gear.packText(it) } ?: "Утяжелитель не собрать из того, что осталось от гантелей",
        ts(14.sp, if (p == null) C.Danger else C.Soft),
        Modifier.padding(top = 4.dp),
    )
}

@Composable
private fun Line(name: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Txt(name, ts(14.sp, C.Soft), Modifier.weight(1f))
        Txt(value, T.meta)
    }
}

/**
 * Ползунок по весам, что собираются: шаг — следующий собираемый вес, а не 0,5. Тянуть, нажать в
 * точку; каждое деление отдаёт толчок.
 */
@Composable
private fun WeightSlider(values: List<Double>, index: Int, onIndex: (Int) -> Unit) {
    val n = values.size
    val pos by animateFloatAsState(index.toFloat(), tween(if (reducedMotion()) 0 else SWAP_MS))
    val pickAt by rememberUpdatedState(onIndex)
    val measurer = rememberTextMeasurer()
    val label = ts(12.sp, C.Muted)
    val pad = 16.dp
    fun at(x: Float, width: Float, padPx: Float): Int =
        if (n <= 1) 0 else ((x - padPx) / (width - 2 * padPx) * (n - 1)).roundToInt().coerceIn(0, n - 1)
    Canvas(
        Modifier.fillMaxWidth().height(56.dp)
            .semantics { contentDescription = "Вес гантели" }
            // Палец на ползунке — весь жест его, и без сдвига тоже: иначе прокрутка страницы
            // подхватит касание (docs/preview.md)
            .pointerInput(n) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    pickAt(at(down.position.x, size.width.toFloat(), pad.toPx()))
                    while (true) {
                        val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        if (!c.pressed) break
                        c.consume()
                        pickAt(at(c.position.x, size.width.toFloat(), pad.toPx()))
                    }
                }
            },
    ) {
        val x0 = pad.toPx()
        val x1 = size.width - x0
        val y = 18.dp.toPx()
        fun xOf(k: Float) = if (n <= 1) (x0 + x1) / 2 else x0 + (x1 - x0) * k / (n - 1)
        drawLine(C.Field, Offset(x0, y), Offset(x1, y), 6.dp.toPx(), StrokeCap.Round)
        drawLine(C.NextLine, Offset(x0, y), Offset(xOf(pos), y), 6.dp.toPx(), StrokeCap.Round)
        // Деления — каждый собираемый вес; подписи — края и круглые 5, 10, 15…, если не налезают
        values.indices.forEach { k ->
            drawCircle(if (k <= pos) C.Lime.copy(alpha = 0.7f) else C.Dash, 1.5.dp.toPx(), Offset(xOf(k.toFloat()), y + 12.dp.toPx()))
        }
        val gap = 30.dp.toPx()
        val last = xOf((n - 1).toFloat())
        var prev = Float.NEGATIVE_INFINITY
        values.indices.filter { it == 0 || it == n - 1 || values[it] % 5.0 == 0.0 }.forEach { k ->
            val x = xOf(k.toFloat())
            if (x - prev < gap || (k != n - 1 && last - x < gap)) return@forEach
            val r = measurer.measure(kg(values[k]), label)
            drawText(r, topLeft = Offset(x - r.size.width / 2f, y + 18.dp.toPx()))
            prev = x
        }
        val thumb = Offset(xOf(pos), y)
        // Бегунок — торец блина: сталь, проточка и лаймовая втулка
        val tr = 13.dp.toPx()
        drawCircle(Color(0x66000000), tr, thumb + Offset(0f, 2.dp.toPx()))
        drawCircle(steel(thumb.y - tr, thumb.y + tr), tr, thumb)
        drawCircle(Color(0xFF1B1E22), tr * 0.66f, thumb)
        drawCircle(C.Lime, tr * 0.36f, thumb)
    }
}

/** Блин стороны: вид в [Gear.plates] и какой он по счёту среди одинаковых — так он узнаётся между сборками. */
private data class PlateKey(val type: Int, val nth: Int)

/** Где блин и виден ли: [slot] — место от центра, [shown] — 0…1, [hot] — подсвечен. */
private class PlateAt(val type: Int, slot: State<Float>, shown: State<Float>, val hot: Boolean) {
    val slot by slot
    val shown by shown
}

/**
 * Схема гантели: гриф, блины одной толщины, диаметр — по корню из веса (площадь блина растёт с
 * весом), тяжёлые у центра, лёгкие к краям, на конце замок: у быстрого грифа ([Handle.quick])
 * гайка Вейдера, у долгого — барашек. Новый вес — блины навешиваются и
 * снимаются до затяжки замков. Масштаб общий для всех грифов эквипа: короткий гриф и выглядит короче.
 * Гриф по [Handle.material]: сталь с насечкой или рельефный пластик; к муфтам — скругление.
 * С [against] блины, которых в той сборке нет, подсвечены цветом [mark]: на «стало» лаймом —
 * надеть, на «было» красным — снять.
 */
@Composable
internal fun DumbbellArt(gear: Gear, d: Dumbbell, modifier: Modifier, against: Dumbbell? = null, mark: Color = C.Lime, interactive: Boolean = false) {
    val order = d.side.withIndex().filter { it.value > 0 }
        .sortedByDescending { gear.plates[it.index].weight }
        .flatMap { (t, k) -> List(k) { PlateKey(t, it) } }
    val keys = remember(gear) { gear.plates.indices.flatMap { t -> List(gear.plates[t].count / 2) { PlateKey(t, it) } } }
    // Больше всего блинов на сторону на этом грифе — под столько делится место
    val most = remember(gear, d.handle) { gear.builds(d.handle).maxOf { it.plates }.coerceAtLeast(1) }
    val moving = interactive && !reducedMotion()
    val swap = if (moving) 245 else 0
    val plates = keys.map { k ->
        key(k) {
            val slot = order.indexOf(k)
            // Для снятого блина помним место, откуда он съезжает.
            val last = remember { IntArray(1) }
            if (slot >= 0) last[0] = slot
            val shown = animateFloatAsState(if (slot >= 0) 1f else 0f, tween(swap))
            val at = animateFloatAsState(last[0].toFloat(), tween(swap))
            PlateAt(k.type, at, shown, against != null && k.nth >= against.side[k.type])
        }
    }
    val hd = gear.handles[d.handle]
    // При каждом изменении отменяем и ожидание, и уже начатую затяжку.
    val lock = remember(gear) { Animatable(1f) }
    var previous by remember(gear) { mutableStateOf(d) }
    LaunchedEffect(gear, d, moving) {
        val changed = previous != d
        previous = d
        if (moving && changed) {
            lock.snapTo(0f)
            delay(swap + 1000L)
            lock.animateTo(0.25f, tween(160, easing = LinearOutSlowInEasing))
            lock.animateTo(1f, tween(if (hd.quick) 425 else 560, easing = LinearOutSlowInEasing))
        } else lock.snapTo(1f)
    }
    // Блинов в эквипе может не быть — рисуется пустой гриф
    val heaviest = gear.plates.maxOfOrNull { it.weight } ?: 1.0
    val longest = gear.handles.filter { it.count > 0 }.maxOf { length(it) }
    val metal = hd.material?.startsWith("метал") == true
    val measurer = rememberTextMeasurer()
    val font = ts(10.sp, weight = FontWeight.Bold)
    val labels = remember(gear, measurer, font) { gear.plates.map { measurer.measure(it.label, font) } }
    Canvas(modifier) {
        val cy = size.height / 2
        val mm = size.width * 0.93f / longest.toFloat()
        val dMax = size.height * 0.96f
        val sleeve = (hd.sleeveMm * mm).toFloat()
        val grip = ((length(hd) - 2 * hd.sleeveMm) * mm).toFloat()
        val collar = 7.dp.toPx()
        val nutW = (if (hd.quick) 10 else 12).dp.toPx()
        val t = ((sleeve - nutW - 2.dp.toPx()) / most).coerceAtLeast(2f)
        val start = grip / 2 + collar
        fun plateX(p: PlateAt) = start + p.slot * t + (1f - p.shown) * (sleeve - p.slot * t)
        val gripH = size.height * 0.13f
        val collarH = size.height * 0.34f
        // Скругление от рукояти к муфте: по горизонтали чуть дальше, чем по высоте
        val reach = (collarH - gripH) / 2 * 1.3f
        val skin = { top: Float, bottom: Float -> if (metal) steel(top, bottom) else plastic(top, bottom) }
        val gTop = cy - gripH / 2
        val gBot = cy + gripH / 2
        drawRoundRect(skin(gTop, gBot), Offset(center.x - grip / 2, gTop), Size(grip, gripH), CornerRadius(gripH / 2))
        if (metal) {
            // Насечка — косая сетка от скругления до скругления: бороздка и светлая грань под ней
            val span = grip / 2 - reach - 4.dp.toPx()
            val k0 = center.x - span
            val k1 = center.x + span
            val ink = Color.Black.copy(alpha = 0.42f)
            val edge = Color.White.copy(alpha = 0.3f)
            val low = 0.7.dp.toPx()
            clipRect(k0, gTop, k1, gBot) {
                var x = k0 - gripH
                while (x < k1) {
                    drawLine(edge, Offset(x, gTop + low), Offset(x + gripH, gBot + low), 0.6.dp.toPx())
                    drawLine(edge, Offset(x + gripH, gTop + low), Offset(x, gBot + low), 0.6.dp.toPx())
                    drawLine(ink, Offset(x, gTop), Offset(x + gripH, gBot), 0.6.dp.toPx())
                    drawLine(ink, Offset(x + gripH, gTop), Offset(x, gBot), 0.6.dp.toPx())
                    x += 3.5.dp.toPx()
                }
            }
        } else {
            // Рёбра — кольца чуть выше рукояти: свет слева, тень справа
            val step = 4.dp.toPx()
            val ribW = 2.2.dp.toPx()
            val ribH = gripH * 1.2f
            val n = ((grip - 2 * (reach + 3.dp.toPx())) / step).toInt().coerceAtLeast(0)
            val x0 = center.x - (n - 1) * step / 2
            for (k in 0 until n) {
                val x = x0 + k * step - ribW / 2
                drawRoundRect(plastic(cy - ribH / 2, cy + ribH / 2, lift = 0.08f), Offset(x, cy - ribH / 2), Size(ribW, ribH), CornerRadius(ribW / 2))
                drawLine(Color.White.copy(alpha = 0.14f), Offset(x + ribW * 0.25f, cy - ribH * 0.4f), Offset(x + ribW * 0.25f, cy + ribH * 0.2f), 0.6.dp.toPx())
                drawLine(Color.Black.copy(alpha = 0.4f), Offset(x + ribW + 0.5.dp.toPx(), cy - gripH * 0.4f), Offset(x + ribW + 0.5.dp.toPx(), cy + gripH * 0.4f), 0.8.dp.toPx())
            }
        }
        // Правая половина; левая — та же в зеркале
        val visible = plates.filter { it.shown > 0f }.sortedBy { it.shown }
        val half: DrawScope.() -> Unit = {
            val sleeveH = size.height * 0.075f
            val sTop = cy - sleeveH / 2
            val sx = center.x + start
            drawRoundRect(skin(sTop, cy + sleeveH / 2), Offset(sx, sTop), Size(sleeve, sleeveH), CornerRadius(sleeveH / 2))
            // Резьба там, где блинов нет
            var x = sx + 1.dp.toPx()
            while (x < sx + sleeve - 2.dp.toPx()) {
                drawLine(Color.Black.copy(alpha = if (metal) 0.25f else 0.4f), Offset(x, sTop), Offset(x + 1.2.dp.toPx(), cy + sleeveH / 2), 0.6.dp.toPx())
                x += 2.dp.toPx()
            }
            val xg = center.x + grip / 2
            val cTop = cy - collarH / 2
            val cBot = cy + collarH / 2
            val fillet = Path().apply {
                moveTo(xg - reach, gTop)
                quadraticTo(xg, gTop, xg, cTop + collar / 2)
                lineTo(xg + collar / 2, cTop + collar / 2)
                lineTo(xg + collar / 2, cBot - collar / 2)
                lineTo(xg, cBot - collar / 2)
                quadraticTo(xg, gBot, xg - reach, gBot)
                close()
            }
            drawPath(fillet, skin(cTop, cBot))
            drawRoundRect(skin(cTop, cBot), Offset(xg, cTop), Size(collar, collarH), CornerRadius(1.5.dp.toPx()))
            drawLine(Color.Black.copy(alpha = 0.45f), Offset(xg + collar * 0.45f, cTop), Offset(xg + collar * 0.45f, cBot), 1.dp.toPx())
            visible.forEach { p ->
                val plate = gear.plates[p.type]
                val dia = (dMax * sqrt(plate.weight / heaviest).toFloat()).coerceAtLeast(size.height * 0.3f) * (0.7f + 0.3f * p.shown)
                val metalPlate = plate.material?.startsWith("метал") == true
                disc(Offset(center.x + plateX(p) + t * 0.03f, cy - dia / 2), Size(t * 0.94f, dia), metalPlate, p.shown, mark.takeIf { p.hot })
            }
            val phase = lock.value
            if (phase > 0f) {
                val seat = sx + order.size * t + 1.dp.toPx()
                val tip = sx + sleeve
                val turn = ((phase - 0.25f) / 0.75f).coerceAtLeast(0f)
                val x = if (phase < 0.25f) tip + (size.width - tip) * (1f - phase * 4f)
                    else tip + (seat - tip) * turn
                val angle = turn * (if (hd.quick) 6f else 4f) * kotlin.math.PI.toFloat()
                if (hd.quick) weiderNut(x, cy, nutW, size.height, angle)
                else wingNut(x, cy, nutW, size.height, angle)
            }
        }
        half()
        scale(-1f, 1f, pivot = center) { half() }
        // Вес на ободе блина; на мелких схемах подсказок не помещается
        if (t >= 11.dp.toPx()) visible.forEach { p ->
            if (p.shown <= 0.5f || p.hot) return@forEach
            val text = labels[p.type]
            val ink = if (gear.plates[p.type].material?.startsWith("метал") == true) Color(0xE6101214) else Color(0xE6DDE2E7)
            for (dir in listOf(-1f, 1f)) {
                val c = Offset(center.x + dir * (plateX(p) + 0.5f * t), cy)
                rotate(-90f, c) { drawText(text, ink, Offset(c.x - text.size.width / 2f, c.y - text.size.height / 2f), alpha = p.shown) }
            }
        }
    }
}

private val ironStops = listOf(0f to 0xFF2A2E33, 0.07f to 0xFF59616A, 0.24f to 0xFF7B848E, 0.36f to 0xFF454B53, 0.7f to 0xFF202429, 1f to 0xFF0D0F11).map { it.first to Color(it.second) }
private val chromeStops = listOf(0f to 0xFF5A6169, 0.07f to 0xFFB9C0C7, 0.24f to 0xFFF4F6F8, 0.36f to 0xFFA3ABB3, 0.7f to 0xFF666D76, 1f to 0xFF2C3036).map { it.first to Color(it.second) }

/**
 * Блин с ребра: цилиндр со снятыми фасками и двумя проточками. Металлический — светлая сталь,
 * пластиковый — чёрный чугун. [hot] — блин, который снимают или надевают.
 */
private fun DrawScope.disc(o: Offset, s: Size, metal: Boolean, shown: Float, hot: Color?) {
    val c = minOf(s.width * 0.22f, 4.dp.toPx())
    val r = o.x + s.width
    val b = o.y + s.height
    val body = Path().apply {
        moveTo(o.x + c, o.y); lineTo(r - c, o.y); lineTo(r, o.y + c); lineTo(r, b - c)
        lineTo(r - c, b); lineTo(o.x + c, b); lineTo(o.x, b - c); lineTo(o.x, o.y + c); close()
    }
    val stops = (if (metal) chromeStops else ironStops).map { (at, color) -> at to if (hot == null) color else lerp(color, hot, 0.6f) }
    drawPath(body, Brush.verticalGradient(*stops.toTypedArray(), startY = o.y, endY = b), alpha = shown)
    // Торцы уходят в тень, грань к рукояти ловит свет
    drawPath(
        body,
        Brush.horizontalGradient(
            0f to Color(0x59FFFFFF), 0.12f to Color(0x14FFFFFF), 0.22f to Color.Transparent, 0.72f to Color.Transparent, 1f to Color(0x99000000),
            startX = o.x, endX = r,
        ),
        alpha = shown,
    )
    if (s.width >= 8.dp.toPx()) for (x in listOf(o.x + s.width * 0.17f, o.x + s.width * 0.83f)) {
        drawLine(Color(0x80000000), Offset(x, o.y + c), Offset(x, b - c), 1.dp.toPx(), alpha = shown)
        drawLine(Color(0x2EFFFFFF), Offset(x + 1.dp.toPx(), o.y + c), Offset(x + 1.dp.toPx(), b - c), 0.6.dp.toPx(), alpha = shown)
    }
    drawPath(body, hot ?: Color(0xFF07080A), style = Stroke((if (hot == null) 0.8 else 1.5).dp.toPx()), alpha = shown)
}

/** Полированная сталь: тёмные края, яркий блик чуть выше оси. */
private fun steel(top: Float, bottom: Float) = Brush.verticalGradient(
    0f to Color(0xFF575E66), 0.28f to Color(0xFFCDD3D9), 0.4f to Color(0xFFF7F9FA),
    0.58f to Color(0xFFA6ADB5), 1f to Color(0xFF50575F),
    startY = top, endY = bottom,
)

/** Матовый тёмный пластик: свет сверху, без блика; [lift] — светлее для выступающих рёбер. */
private fun plastic(top: Float, bottom: Float, lift: Float = 0f) = Brush.verticalGradient(
    listOf(Color(0xFF484E56), Color(0xFF30343A), Color(0xFF1E2125)).map { lerp(it, Color.White, lift) },
    startY = top, endY = bottom,
)

/** Длина грифа целиком, мм; не замерена — рукоять 140 мм. */
private fun length(h: Handle) = h.lengthMm ?: (2 * h.sleeveMm + 140)

/**
 * Гайка Вейдера сбоку: прижимной фланец к блинам и корпус с рифлением под пальцы, к концу чуть
 * уже — её крутят рукой за секунды.
 */
private fun DrawScope.weiderNut(x: Float, cy: Float, w: Float, h: Float, angle: Float) {
    val color = steel(cy - h * 0.15f, cy + h * 0.15f)
    val groove = Color(0xFF33383E)
    val flangeW = w * 0.28f
    val flangeH = h * 0.3f
    drawRoundRect(color, Offset(x, cy - flangeH / 2), Size(flangeW, flangeH), CornerRadius(flangeW * 0.4f))
    val bodyX = x + flangeW
    val bodyW = w - flangeW
    val inner = h * 0.25f
    val outer = h * 0.21f
    val body = Path().apply {
        moveTo(bodyX, cy - inner / 2)
        lineTo(bodyX + bodyW - 1.dp.toPx(), cy - outer / 2)
        quadraticTo(bodyX + bodyW, cy - outer / 2, bodyX + bodyW, cy - outer / 2 + 1.dp.toPx())
        lineTo(bodyX + bodyW, cy + outer / 2 - 1.dp.toPx())
        quadraticTo(bodyX + bodyW, cy + outer / 2, bodyX + bodyW - 1.dp.toPx(), cy + outer / 2)
        lineTo(bodyX, cy + inner / 2)
        close()
    }
    drawPath(body, color)
    // Рифление: продольные риски по корпусу
    for (k in 0 until 8) {
        val a = angle + k * kotlin.math.PI.toFloat() / 4f
        val light = cos(a)
        if (light <= 0f) continue
        val y = cy + sin(a) * outer * 0.43f
        drawLine(groove.copy(alpha = light), Offset(bodyX + 1.dp.toPx(), y), Offset(bodyX + bodyW - 1.5.dp.toPx(), y), 1.dp.toPx())
    }
    drawLine(C.Lime, Offset(bodyX, cy - inner / 2), Offset(bodyX, cy + inner / 2), 1.5.dp.toPx())
}

/** Барашек сбоку: втулка и два крыла вверх и вниз. */
private fun DrawScope.wingNut(x: Float, cy: Float, w: Float, h: Float, angle: Float) {
    val hubH = h * 0.2f
    val color = steel(cy - hubH * 1.6f, cy + hubH * 1.6f)
    drawRoundRect(color, Offset(x, cy - hubH / 2), Size(w, hubH), CornerRadius(w * 0.3f))
    val wing = h * 0.15f * kotlin.math.abs(cos(angle))
    for (dir in listOf(-1f, 1f)) {
        val p = Path().apply {
            moveTo(x + w * 0.1f, cy + dir * hubH * 0.4f)
            lineTo(x + w * 0.15f, cy + dir * (hubH / 2 + wing * 0.6f))
            quadraticTo(x + w * 0.5f, cy + dir * (hubH / 2 + wing * 1.15f), x + w * 1.05f, cy + dir * (hubH / 2 + wing * 0.75f))
            lineTo(x + w * 0.9f, cy + dir * hubH * 0.4f)
            close()
        }
        drawPath(p, color)
    }
    drawLine(C.Lime, Offset(x + w * 0.12f, cy - hubH / 2), Offset(x + w * 0.12f, cy + hubH / 2), 1.5.dp.toPx())
}
