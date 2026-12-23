package train.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import train.core.BlockPasses
import train.core.Dumbbell
import train.core.Gear
import train.core.GearMoment
import train.core.GearPlan
import train.core.Rebuild
import train.core.WorkoutLayout
import train.core.dumbbellNeeds
import train.core.kg
import train.core.moments
import train.core.nextUnfinished
import train.core.packText
import train.core.plateName
import train.core.roundWeight
import train.core.schedule
import train.core.Session
import train.core.weight

// Подсказки сборок в плане и на тренировке (ADR 0017): что собрать в начале и что переставить
// перед подходом. Считает core из эквипа профиля и раскладки — формат плана не меняется

/** Сборки по ходу раскладки: [moments] — подход за подходом, что на грифах. */
class GearRun(val gear: Gear, val plan: GearPlan, val moments: List<GearMoment>) {
    val start get() = plan.steps.firstOrNull { it.need == null }

    /**
     * Блоки, где работает гантель грифа [slot], собранная перед подходом [from] (`-1` — в начале),
     * пока её не переставят.
     */
    fun blocksOf(slot: Int, from: Int): List<Int> {
        val out = mutableListOf<Int>()
        for (i in maxOf(from, 0) until moments.size) {
            val m = moments[i]
            if (i != from && m.step?.changes?.any { it.slot == slot } == true) break
            if (slot in m.uses) out += m.need.block
        }
        return out.distinct()
    }

    /** Подход, что идёт дальше: первый, чей подход в тренировке не отмечен. */
    fun next(passes: List<BlockPasses>): Int? = moments.nextUnfinished(passes)

    private fun w(d: Dumbbell) = roundWeight(gear.weight(d))

    /** Чем работает подход: «2×9 кг», «9 + 4 кг», «груз 6 кг». */
    fun usesText(m: GearMoment): String {
        val ws = m.uses.mapNotNull { m.rig[it] }.map(::w).sortedDescending()
        val dumbbells = when {
            ws.isEmpty() -> null
            ws.size > 1 && ws.distinct().size == 1 -> "${ws.size}×${kg(ws[0])} кг"
            else -> ws.joinToString(" + ") { kg(it) } + " кг"
        }
        return listOfNotNull(dumbbells, m.need.load?.let { "груз ${kg(it)} кг" }).joinToString(" · ")
    }

    /** Гантельбилдер на сборку подхода: тяжёлая гантель, пара — если вторая такая же. */
    fun preset(m: GearMoment): BuilderPreset {
        val ds = m.uses.mapNotNull { m.rig[it] }.sortedByDescending { gear.weight(it) }
        val d = ds.firstOrNull()
        val same = ds.filter { d != null && it.handle == d.handle && w(it) == w(d) }.take(2)
        return BuilderPreset(d?.handle, d?.let(::w), same.size > 1, m.need.load, same)
    }

    fun preset(d: Dumbbell, n: Int) = BuilderPreset(d.handle, w(d), n > 1, null, List(minOf(n, 2)) { d })
}

/** Сборки раскладки по эквипу профиля; эквипа нет или гантели не нужны — `null`. */
fun AppState.gearRun(layout: WorkoutLayout, current: Session? = null): GearRun? {
    val g = gear ?: return null
    val needs = current?.dumbbellNeeds({ exercise(it)?.implements ?: 1 }, { exercise(it)?.nameRu })
        ?: layout.dumbbellNeeds({ exercise(it)?.implements ?: 1 }, { exercise(it)?.nameRu })
    if (needs.isEmpty()) return null
    val plan = g.schedule(needs)
    return GearRun(g, plan, g.moments(needs, plan))
}

fun AppState.openBuilder(preset: BuilderPreset? = null) {
    builderPreset = preset
    go(Screen.Dumbbells)
}

private fun Gear.empty(handle: Int) = Dumbbell(handle, List(plates.size) { 0 })

/** Блины стороны через «+»: «2,5 + 2 + 1,25 металл». */
private fun Gear.sidePlus(side: List<Int>): String =
    side.withIndex().filter { it.value > 0 }.sortedByDescending { plates[it.index].weight }
        .flatMap { (i, k) -> List(k) { plateName(i) } }.joinToString(" + ")

/** Чего нет в [b] против [a], на сторону. */
private fun minusSide(a: Dumbbell?, b: Dumbbell?, n: Int) =
    List(n) { ((a?.side?.get(it) ?: 0) - (b?.side?.get(it) ?: 0)).coerceAtLeast(0) }

/** П1: карточка «Сборка» в плане — что собрать в начале и перестановки «было → стало». */
@Composable
fun AssemblyCard(app: AppState, run: GearRun, titles: List<String>, tints: List<Tint>) {
    val g = run.gear
    val steps = run.plan.steps.filter { it.need != null }
    Surface(Modifier.fillMaxWidth(), C.Panel, radius = 12.dp) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Txt("Сборка", T.strong, Modifier.weight(1f))
                Txt("Гантельбилдер", ts(14.sp, C.Lime), Modifier.tap { app.openBuilder() })
            }
            Txt(changesText(run.plan, steps.size), T.meta)
            Txt("Начало", T.label)
            val start = run.start?.changes.orEmpty().mapNotNull { c -> c.to?.let { c.slot to it } }
            start.groupBy({ it.second }, { it.first }).entries.sortedByDescending { g.weight(it.key) }.forEach { (d, slots) ->
                val blocks = slots.flatMap { run.blocksOf(it, -1) }.distinct()
                Column(Modifier.fillMaxWidth().tap { app.openBuilder(run.preset(d, slots.size)) }, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        DumbbellArt(g, d, Modifier.weight(1f).height(56.dp))
                        Column(Modifier.width(118.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Txt((if (slots.size > 1) "${slots.size}× " else "") + "${kg(roundWeight(g.weight(d)))} кг", ts(17.sp, weight = FontWeight.Bold))
                            Txt(g.handles[d.handle].name, T.small, maxLines = 2)
                        }
                    }
                    Txt(g.sidePlus(d.side).ifEmpty { "без блинов" } + if (d.side.any { it > 0 }) " на сторону" else "", ts(13.sp, C.Soft))
                    Arrows(blocks, titles, tints)
                }
            }
            run.start?.pack?.let { Txt("Груз: " + g.packText(it), ts(13.sp, C.Soft)) }
            run.moments.forEachIndexed { i, m ->
                val step = m.step ?: return@forEachIndexed
                val tint = tints[m.need.block]
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box1px(tint.line)
                    Txt("Перед «${m.need.at}»", ts(14.sp, tint.tint, FontWeight.SemiBold))
                    step.changes.groupBy { it.from to it.to }.forEach { (ft, cs) ->
                        Column(Modifier.fillMaxWidth().tap { app.openBuilder(run.preset(m)) }, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Swap(g, cs.first(), 48.dp)
                            Txt(
                                (if (cs.size > 1) "${cs.size}× " else "") + g.handles[(ft.second ?: ft.first)!!.handle].name + ": " +
                                    (ft.first?.let { kg(roundWeight(g.weight(it))) } ?: "пустой") + " → " +
                                    (ft.second?.let { kg(roundWeight(g.weight(it))) } ?: "пустой"),
                                ts(13.sp, C.Soft),
                            )
                            DiffLines(g, ft.first, ft.second, 13.sp)
                            Arrows(cs.flatMap { run.blocksOf(it.slot, i) }.distinct(), titles, tints)
                        }
                    }
                    if (step.repack) Txt("Груз: " + (step.pack?.let { g.packText(it) } ?: "разобрать"), ts(13.sp, C.Soft))
                }
            }
            run.plan.missing.forEach { n ->
                Txt("Не собрать: ${n.at} — " + (n.weights.map { kg(it) } + listOfNotNull(n.load?.let { "груз ${kg(it)}" })).joinToString(" + "), ts(13.sp, C.Danger))
            }
        }
    }
}

private fun changesText(plan: GearPlan, steps: Int): String {
    if (steps == 0) return "Собрал в начале — и до конца ничего не переставлять"
    // Остановок меньше, чем перестановок: за одну перебирают обе гантели и груз
    val parts = listOfNotNull(
        plan.quickChanges.takeIf { it > 0 }?.let { "гантель быстро ×$it" },
        plan.slowChanges.takeIf { it > 0 }?.let { "гантель долго ×$it" },
        plan.packChanges.takeIf { it > 0 }?.let { "груз ×$it" },
    )
    return "Переставлять $steps ${plural(steps, "раз", "раза", "раз")}" + if (parts.isEmpty()) "" else ": " + parts.joinToString(", ")
}

@Composable
private fun Box1px(color: Color) = Box(Modifier.fillMaxWidth().height(1.dp).background(color))

/** Стрелки к блокам, где гантель в работе, — цветом блока, как на экране плана. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Arrows(blocks: List<Int>, titles: List<String>, tints: List<Tint>) {
    if (blocks.isEmpty()) return
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        blocks.forEach { b ->
            val t = tints.getOrNull(b) ?: return@forEach
            Surface(bg = t.card, border = t.line, radius = 8.dp) {
                Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Arrow(t.tint, 18.dp)
                    Txt(titles.getOrNull(b) ?: "", ts(12.sp, t.tint, FontWeight.SemiBold))
                }
            }
        }
    }
}

/** Стрелка вправо. */
@Composable
private fun Arrow(color: Color, width: Dp) {
    Canvas(Modifier.size(width, width * 0.6f)) {
        val stroke = 2.dp.toPx()
        val cy = size.height / 2
        val head = size.height * 0.45f
        drawLine(color, Offset(0f, cy), Offset(size.width - stroke, cy), stroke, StrokeCap.Round)
        val p = Path().apply {
            moveTo(size.width - head, cy - head)
            lineTo(size.width - stroke / 2, cy)
            lineTo(size.width - head, cy + head)
        }
        drawPath(p, color, style = Stroke(stroke, cap = StrokeCap.Round))
    }
}

/** Было → стало: что снять — красным на «было», что надеть — лаймом на «стало». */
@Composable
private fun Swap(g: Gear, c: Rebuild, height: Dp) {
    val h = (c.to ?: c.from)!!.handle
    val from = c.from ?: g.empty(h)
    val to = c.to ?: g.empty(h)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        DumbbellArt(g, from, Modifier.weight(1f).height(height), against = to, mark = C.Danger)
        Arrow(C.Muted, 20.dp)
        DumbbellArt(g, to, Modifier.weight(1f).height(height), against = from, mark = C.Lime)
    }
}

@Composable
private fun DiffLines(g: Gear, from: Dumbbell?, to: Dumbbell?, size: TextUnit) {
    val off = minusSide(from, to, g.plates.size)
    val on = minusSide(to, from, g.plates.size)
    if (off.any { it > 0 }) Txt("Снять с каждой стороны: " + g.sidePlus(off), ts(size, C.Danger, FontWeight.Medium))
    if (on.any { it > 0 }) Txt("Надеть на каждую сторону: " + g.sidePlus(on), ts(size, C.Lime, FontWeight.Medium))
}

/** Т1: большая плашка в отдыхе перед подходом, где надо переставить; [onHide] — ✕ в углу. */
@Composable
fun ChangePlate(app: AppState, run: GearRun, m: GearMoment, title: String, tint: Tint, onHide: () -> Unit) {
    val step = m.step ?: return
    val g = run.gear
    Surface(Modifier.fillMaxWidth().tap { app.openBuilder(run.preset(m)) }, tint.card, tint.tint, 10.dp) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Txt("Переставь перед «${m.need.at}»", ts(16.sp, tint.tint, FontWeight.Bold), Modifier.weight(1f))
                Txt(title, T.small)
                IconBtn(Icon.Close, onHide, size = 32.dp, iconSize = 18.dp, label = "Скрыть перестановку")
            }
            step.changes.groupBy { it.from to it.to }.forEach { (ft, cs) ->
                Swap(g, cs.first(), 76.dp)
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Txt(ft.first?.let { kg(roundWeight(g.weight(it))) } ?: "пустой", ts(26.sp, C.Soft, FontWeight.Bold))
                    Txt("→", ts(22.sp, C.Muted, FontWeight.Bold))
                    Txt(ft.second?.let { kg(roundWeight(g.weight(it))) + " кг" } ?: "пустой", ts(26.sp, C.Lime, FontWeight.Bold))
                    Txt(
                        (if (cs.size > 1) "×${cs.size} · " else "") + g.handles[(ft.second ?: ft.first)!!.handle].name,
                        T.meta, Modifier.weight(1f).padding(bottom = 4.dp), maxLines = 2,
                    )
                }
                DiffLines(g, ft.first, ft.second, 15.sp)
            }
            if (step.repack) Txt("Груз: " + (step.pack?.let { g.packText(it) } ?: "разобрать"), ts(15.sp, C.Soft, FontWeight.Medium))
        }
    }
}

/** П2: метка сборки на карточке упражнения в плане; «⇔» — перед ним перестановка. */
@Composable
fun AssemblyTag(app: AppState, run: GearRun, itemId: kotlin.uuid.Uuid, tint: Tint) {
    val mine = run.moments.filter { it.need.itemId == itemId }
    val m = mine.firstOrNull() ?: return
    val change = mine.any { it.step != null }
    Txt(
        (if (change) "⇔ " else "") + run.usesText(m),
        ts(13.sp, if (change) C.Lime else tint.tint, FontWeight.SemiBold),
        Modifier.tap { app.openBuilder(run.preset(m)) },
    )
}
