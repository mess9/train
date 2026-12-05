package train.app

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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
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
import train.core.plateName
import train.core.roundWeight
import train.core.setup
import train.core.sideText
import train.core.weight
import train.core.weights

// Гантельбилдер (ADR 0017): эквип из профиля, расчёт — core. Эквип правит тренер через CLI

/** Эквип из профиля, если в нём есть грифы. */
val AppState.gear: Gear? get() = cache.profile?.gear?.takeIf { it.handles.isNotEmpty() }

/** Анимация блинов: навесить или снять. */
private const val SWAP_MS = 150

@Composable
fun DumbbellScreen(app: AppState) {
    val gear = app.gear
    // Выбор переживает поворот экрана; ушёл с экрана — всё сначала
    var handle by rememberSaveable { mutableStateOf(0) }
    var picked by rememberSaveable { mutableStateOf<Double?>(null) }
    var pair by rememberSaveable { mutableStateOf(false) }
    var load by rememberSaveable { mutableStateOf(0.0) }
    Page {
        BackLink("Назад", app::back)
        Txt("Гантельбилдер", T.h1, Modifier.padding(top = 20.dp, bottom = 12.dp))
        if (gear == null) {
            Txt("Эквипа нет. Его заносит тренер: грифы и блины с фактическим весом и толщиной.", T.meta)
            return@Page
        }
        val h = handle.coerceIn(gear.handles.indices)
        val two = pair && gear.handles[h].count >= 2
        // Один вид грифа — выбирать нечего; один гриф — пары не будет
        if (gear.handles.size > 1) Chips(gear.handles.map { it.name.cap() }, h) { handle = it }
        if (gear.handles[h].count >= 2) {
            Gap(8.dp)
            Chips(listOf("Гантель", "Пара"), if (two) 1 else 0) { pair = it == 1 }
        }
        // Веса, что собираются на этом грифе: для пары — только те, на которые хватит блинов на обе
        val ws = remember(gear, h, two) {
            gear.weights(h).map { it.first }.filter { w -> !two || gear.assemble(listOf(w, w), listOf(h, h)) != null }
        }
        if (ws.isEmpty()) {
            Txt("Парой на этом грифе ничего не собрать.", T.meta, Modifier.padding(top = 16.dp))
            return@Page
        }
        val w = picked?.let { p -> ws.minBy { abs(it - p) } } ?: ws[ws.size / 2]
        val i = ws.indexOf(w)
        val pick = { k: Int -> if (k in ws.indices && k != i) { haptic(Haptic.Tick); picked = ws[k] } }
        val targets = List(if (two) 2 else 1) { w }
        val wl = load.takeIf { it > 0 }
        val got = remember(gear, h, w, two, wl) { gear.setup(targets, wl, List(targets.size) { h }) }
        val built = got?.dumbbells?.map { it.second } ?: listOf(gear.weights(h).first { it.first == w }.second)

        Gap(16.dp)
        built.distinct().forEachIndexed { n, d ->
            key(n) { DumbbellArt(gear, d, Modifier.fillMaxWidth().height(if (built.distinct().size > 1) 110.dp else 150.dp)) }
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconBtn(Icon.Minus, { pick(i - 1) }, 52.dp, if (i > 0) C.Text else C.Dash, label = "Легче")
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Txt(kg(w), ts(44.sp, weight = FontWeight.Bold))
                    Txt(if (two) " кг ×2" else " кг", ts(18.sp, C.Muted, FontWeight.Medium), Modifier.padding(bottom = 8.dp))
                }
            }
            IconBtn(Icon.Plus, { pick(i + 1) }, 52.dp, if (i < ws.lastIndex) C.Text else C.Dash, label = "Тяжелее")
        }
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (built.distinct().size == 1) Spec(gear, built[0], null)
            else built.forEachIndexed { n, d -> Spec(gear, d, if (n == 0) "первая" else "вторая") }
        }
        Gap(14.dp)
        WeightSlider(ws, i) { pick(it) }

        Section("Утяжелитель")
        val most = remember(gear) { roundWeight(gear.total()) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBtn(Icon.Minus, { if (load > 0) load -= 0.5 }, color = if (load > 0) C.Text else C.Dash, label = "Утяжелитель легче")
            Txt(if (load > 0) "${kg(load)} кг" else "нет", ts(20.sp, weight = FontWeight.SemiBold), Modifier.widthIn(min = 72.dp), align = TextAlign.Center)
            IconBtn(Icon.Plus, { if (load < most) load += 0.5 }, color = if (load < most) C.Text else C.Dash, label = "Утяжелитель тяжелее")
        }
        if (wl != null) LoadText(gear, got?.pack)

        Section("Эквип")
        Surface(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                gear.handles.forEach { Line("${it.name.cap()} ×${it.count}", "${kg(it.weight)} кг · ${kg(it.sleeveMm)} мм на сторону") }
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
    val pos by animateFloatAsState(index.toFloat(), tween(SWAP_MS))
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
        drawCircle(C.Lime, 12.dp.toPx(), thumb)
        drawCircle(C.OnLime, 3.dp.toPx(), thumb)
    }
}

/** Блин стороны: вид в [Gear.plates] и какой он по счёту среди одинаковых — так он узнаётся между сборками. */
private data class PlateKey(val type: Int, val nth: Int)

/** Где блин и виден ли: [slot] — место от центра, [shown] — 0…1. */
private class PlateAt(val type: Int, val slot: Float, val shown: Float)

/**
 * Схема гантели: гриф, блины одной толщины, диаметр — по корню из веса (площадь блина растёт с
 * весом), тяжёлые у центра, лёгкие к краям, барашек на конце. Новый вес — блины навешиваются и
 * снимаются за [SWAP_MS]. Масштаб общий для всех грифов эквипа: короткий гриф и выглядит короче.
 */
@Composable
private fun DumbbellArt(gear: Gear, d: Dumbbell, modifier: Modifier) {
    val order = d.side.withIndex().filter { it.value > 0 }
        .sortedByDescending { gear.plates[it.index].weight }
        .flatMap { (t, k) -> List(k) { PlateKey(t, it) } }
    val keys = remember(gear) { gear.plates.indices.flatMap { t -> List(gear.plates[t].count / 2) { PlateKey(t, it) } } }
    // Больше всего блинов на сторону на этом грифе — под столько делится место
    val most = remember(gear, d.handle) { gear.builds(d.handle).maxOf { it.plates }.coerceAtLeast(1) }
    val plates = keys.map { k ->
        key(k) {
            val slot = order.indexOf(k)
            // Снятый блин гаснет там, где висел
            val last = remember { IntArray(1) }
            if (slot >= 0) last[0] = slot
            val shown by animateFloatAsState(if (slot >= 0) 1f else 0f, tween(SWAP_MS))
            val at by animateFloatAsState(last[0].toFloat(), tween(SWAP_MS))
            PlateAt(k.type, at, shown)
        }
    }
    val nut by animateFloatAsState(order.size.toFloat(), tween(SWAP_MS))
    val hd = gear.handles[d.handle]
    val heaviest = gear.plates.maxOf { it.weight }
    val longest = gear.handles.maxOf { length(it) }
    Canvas(modifier) {
        val cy = size.height / 2
        val mm = size.width * 0.93f / longest.toFloat()
        val dMax = size.height * 0.96f
        val sleeve = (hd.sleeveMm * mm).toFloat()
        val grip = ((length(hd) - 2 * hd.sleeveMm) * mm).toFloat()
        val collar = 5.dp.toPx()
        val nutW = 7.dp.toPx()
        val t = ((sleeve - nutW - 2.dp.toPx()) / most).coerceAtLeast(2f)
        val start = grip / 2 + collar
        // Рукоять с насечкой посередине
        val gripH = size.height * 0.11f
        drawRoundRect(Color(0xFF5A6068), Offset(center.x - grip / 2, cy - gripH / 2), Size(grip, gripH), CornerRadius(gripH / 2))
        for (k in -3..3) {
            val x = center.x + k * gripH * 0.7f
            drawLine(Color(0xFF41464D), Offset(x, cy - gripH * 0.3f), Offset(x, cy + gripH * 0.3f), 1.dp.toPx())
        }
        // Правая половина; левая — та же в зеркале
        val half: DrawScope.() -> Unit = {
            val sleeveH = size.height * 0.075f
            drawRoundRect(Color(0xFF4A5058), Offset(center.x + start, cy - sleeveH / 2), Size(sleeve, sleeveH), CornerRadius(sleeveH / 2))
            val collarH = size.height * 0.26f
            drawRoundRect(Color(0xFF8E949C), Offset(center.x + grip / 2, cy - collarH / 2), Size(collar, collarH), CornerRadius(collar / 2))
            plates.sortedBy { it.shown }.forEach { p ->
                if (p.shown <= 0f) return@forEach
                val plate = gear.plates[p.type]
                val dia = (dMax * sqrt(plate.weight / heaviest).toFloat()).coerceAtLeast(size.height * 0.3f) * (0.7f + 0.3f * p.shown)
                val metal = plate.material?.startsWith("метал") == true
                val x = center.x + start + p.slot * t + t * 0.07f
                val w = t * 0.86f
                val r = CornerRadius(minOf(w * 0.35f, 4.dp.toPx()))
                val o = Offset(x, cy - dia / 2)
                drawRoundRect(if (metal) Color(0xFF9AA1AA) else Color(0xFF30353C), o, Size(w, dia), r, alpha = p.shown)
                drawRoundRect(if (metal) Color(0xFFC3C8CE) else Color(0xFF5A616B), o, Size(w, dia), r, style = Stroke(1.dp.toPx()), alpha = p.shown)
            }
            wingNut(center.x + start + nut * t + 1.dp.toPx(), cy, nutW, size.height)
        }
        half()
        scale(-1f, 1f, pivot = center) { half() }
    }
}

/** Длина грифа целиком, мм; не замерена — рукоять 140 мм. */
private fun length(h: Handle) = h.lengthMm ?: (2 * h.sleeveMm + 140)

/** Барашек сбоку: втулка и два крыла вверх и вниз. */
private fun DrawScope.wingNut(x: Float, cy: Float, w: Float, h: Float) {
    val color = C.Lime
    val hubH = h * 0.16f
    drawRoundRect(color, Offset(x, cy - hubH / 2), Size(w, hubH), CornerRadius(w * 0.3f))
    val wing = h * 0.2f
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
}
