package train.app

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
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
import train.core.Dumbbell
import train.core.Gear
import train.core.Pack
import train.core.assemble
import train.core.kg
import train.core.packRemaining
import train.core.packText
import train.core.plateName
import train.core.present
import train.core.refit
import train.core.roundWeight
import train.core.setup
import train.core.sideText
import train.core.weight
import train.core.weights

// Гантельбилдер (ADR 0017): эквип из профиля, расчёт — core. Эквип правит тренер через CLI

/** Эквип из профиля, если в нём есть хоть один гриф в наличии. */
val AppState.gear: Gear? get() = cache.profile?.gear?.takeIf { it.present.isNotEmpty() }

/**
 * С чего открыть гантельбилдер: гриф [handle] из [Gear.handles], вес [weight], пара ли и груз —
 * сборка из плана или тренировки. [dumbbells] — те самые блины, что в плане: пока выбор не
 * тронут, рисуются они, а не своя сборка гантельбилдера. [now] — с тренировки: для любого
 * выбранного веса видно, что снять и надеть на том, что сейчас на грифах.
 */
data class BuilderPreset(
    val handle: Int?,
    val weight: Double?,
    val pair: Boolean,
    val load: Double?,
    val dumbbells: List<Dumbbell> = emptyList(),
    val now: RigNow? = null,
)

/** Что на грифах (по грифам набора) и в рюкзаке посреди тренировки. */
class RigNow(val rig: List<Dumbbell?>, val pack: Pack?)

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
        // Сверху вниз от общего к частному: что собираем, на чём, сколько
        Segments(listOf("Гантели", "Только груз"), if (onlyLoad) 1 else 0) { onlyLoad = it == 1 }
        // Один вид грифа — выбирать нечего; один гриф — пары не будет
        if (!onlyLoad && have.size > 1) Choice("Гриф", have.map { gear.handles[it].name.cap() }, hi) { handle = it }
        if (!onlyLoad && gear.handles[h].count >= 2) Choice("Сколько", listOf("Гантель", "Пара"), if (two) 1 else 0) { pair = it == 1 }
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

        val refit = remember(gear, built) { preset?.now?.let { gear.refit(it.rig, it.pack, built) } }

        if (w != null) {
            Gap(16.dp)
            Column(Modifier.fillMaxWidth().steelSlab().padding(horizontal = 10.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                built.forEachIndexed { n, d ->
                    key(n) { DumbbellArt(gear, d, Modifier.fillMaxWidth().height(if (two) 112.dp else 158.dp), against = refit?.refits?.getOrNull(n)?.from, interactive = true) }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconBtn(Icon.Minus, { pick(i - 1) }, 52.dp, if (i > 0) C.Text else C.Dash, label = "Легче")
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Txt(kg(w), ts(48.sp, weight = FontWeight.Bold).silver())
                        Txt(if (two) " кг ×2" else " кг", ts(17.sp, C.Muted, FontWeight.Medium), Modifier.padding(bottom = 8.dp))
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
            refit?.let { RefitCard(gear, it) }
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

/** Выбор с подписью слева: дорожки соседних строк стоят одна под другой. */
@Composable
private fun Choice(title: String, labels: List<String>, on: Int, onPick: (Int) -> Unit) {
    Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Txt(title, T.meta, Modifier.width(72.dp))
        Segments(labels, on, Modifier.weight(1f), onPick)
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
        Txt(name, T.note, Modifier.weight(1f))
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
    val pos by animateFloatAsState(index.toFloat(), motion(Motion.QUICK))
    val pickAt by rememberUpdatedState(onIndex)
    val measurer = rememberTextMeasurer()
    val label = T.small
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
