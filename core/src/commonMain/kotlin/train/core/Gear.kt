package train.core

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.uuid.Uuid

/**
 * Набор разборных гантелей (ADR 0017): грифы и блины с фактическим весом и толщиной. Вес гантели —
 * гриф с замками плюс блины, по факту, а не по надписям. Набор пополняется: новая покупка — ещё
 * одна строка в [handles], [plates] или [loose].
 */
@Serializable
data class Gear(
    val handles: List<Handle> = emptyList(),
    val plates: List<Plate> = emptyList(),
    /** Груз, который на гриф не надеть, — только в рюкзак или в руки: бутылки воды. */
    val loose: List<Loose> = emptyList(),
)

/** Груз без посадки: «бутылка 1,5 л». */
@Serializable
data class Loose(val name: String, val weight: Double, val count: Int)

/** Вид гантельного грифа. */
@Serializable
data class Handle(
    /** Имя целиком, как его скажут вслух: «пластиковый гантельный гриф», «штанга». */
    val name: String,
    /** Фактический вес с замками, кг. */
    val weight: Double,
    /**
     * Место под блины на одной стороне, мм: сколько на деле влезает с затянутым замком. Толщины
     * блинов замерены с запасом, поэтому проверенная сборка важнее линейки.
     */
    val sleeveMm: Double,
    val count: Int,
    /** Блины меняются за секунды (гайки Вейдера); иначе перестановка долгая — её избегают. */
    val quick: Boolean = false,
    val lengthMm: Double? = null,
    /** «пластик», «металл»: гантельбилдер рисует гриф рельефным пластиком или сталью. */
    val material: String? = null,
)

/** Вид блина. Все блины садятся на все грифы. */
@Serializable
data class Plate(
    /** Что написано на блине: «2,5». */
    val label: String,
    /** Фактический вес, кг. */
    val weight: Double,
    val thicknessMm: Double,
    /** Сколько штук всего, на все грифы. */
    val count: Int,
    /** «пластик», «металл»: различает блины с одной надписью. */
    val material: String? = null,
)

/**
 * Числовой вес до 0,5 кг — в целях, подходах и сводках; в сборках остаются точные вес и состав.
 * Середина — вниз: 14,25 → 14, 14,26 → 14,5.
 */
fun roundWeight(kg: Double): Double {
    val g = (kg * 1000).roundToLong()
    val q = g / 500
    return (if (g - q * 500 > 250) q + 1 else q) * 0.5
}

/** 12 → «12», 13.85 → «13,85». */
fun kg(x: Double): String {
    val r = (x * 100).roundToLong()
    if (r % 100 == 0L) return (r / 100).toString()
    val s = (abs(r) / 100).toString() + "," + (abs(r) % 100).toString().padStart(2, '0').trimEnd('0')
    return if (r < 0) "-$s" else s
}

private fun grams(kg: Double) = (kg * 1000).roundToInt()

/**
 * Собранная гантель: гриф вида [handle] (индекс в [Gear.handles]) и блины одной стороны — штук каждого
 * вида. [stack] — виды блинов от рукояти к замку; пусто — обычный порядок, тяжёлые у рукояти.
 */
data class Dumbbell(val handle: Int, val side: List<Int>, val stack: List<Int> = emptyList()) {
    val plates: Int get() = side.sum()

    /** Без порядка: пара — одинаковые грифы и блины, в каком бы порядке их ни надели. */
    val set: Dumbbell get() = if (stack.isEmpty()) this else Dumbbell(handle, side)
}

/** Точный вес гантели, кг. */
fun Gear.weight(d: Dumbbell): Double = grams(d) / 1000.0

private fun Gear.grams(d: Dumbbell): Int =
    grams(handles[d.handle].weight) + 2 * d.side.withIndex().sumOf { (i, k) -> k * grams(plates[i].weight) }

/** Имя блина: надпись, а если она есть у двух видов — с материалом («1,25 металл»). */
fun Gear.plateName(i: Int): String {
    val p = plates[i]
    val twin = plates.withIndex().any { (j, o) -> j != i && o.label == p.label }
    return if (twin && p.material != null) "${p.label} ${p.material}" else p.label
}

/** Виды блинов [d] от рукояти к замку, поштучно. */
fun Gear.stack(d: Dumbbell): List<Int> = d.stack.ifEmpty { heavyFirst(d.side) }

private fun Gear.heavyFirst(side: List<Int>) = fromRoot().flatMap { i -> List(side[i]) { i } }

/** Виды блинов от рукояти к замку, если тяжёлые у рукояти: обычный порядок. */
private fun Gear.fromRoot(): List<Int> = plates.indices.sortedByDescending { plates[it].weight }

/** Блины [stack] по порядку: «2,5+2+1,5+1,25 металл»; пусто — «без блинов». */
fun Gear.stackText(stack: List<Int>, plus: String = "+"): String = stack.joinToString(plus) { plateName(it) }.ifEmpty { "без блинов" }

/** Блины гантели: «2,5+2 на сторону»; порядок необычный — добавлено, что он от рукояти. */
fun Gear.sideText(d: Dumbbell, plus: String = "+"): String =
    stackText(stack(d), plus) + (if (d.plates > 0) " на сторону" else "") + if (d.stack.isEmpty()) "" else ", от рукояти"

/** Сколько блинов у рукояти у [a] и [b] общие, по порядку: их не трогают, переставляя одну в другую. */
fun Gear.sharedRoot(a: Dumbbell?, b: Dumbbell?): Int =
    a?.let(::stack).orEmpty().zip(b?.let(::stack).orEmpty()).takeWhile { (x, y) -> x == y }.size

/**
 * Блины [a] снаружи общего с [b] корня, от рукояти к замку: их снять, чтобы из [a] собрать [b], и надеть,
 * чтобы из [b] собрать [a]. Блин, что снимают, только чтобы добраться до корня, — и там и там.
 */
fun Gear.beyond(a: Dumbbell?, b: Dumbbell?): List<Int> = a?.let(::stack).orEmpty().drop(sharedRoot(a, b))

/** «металлический гантельный гриф 13,85 (~14): 2,5+2+1,5 на сторону». */
fun Gear.describe(d: Dumbbell): String {
    val w = weight(d)
    val exact = if (roundWeight(w) == w) kg(w) else "${kg(w)} (~${kg(roundWeight(w))})"
    return "${handles[d.handle].name} $exact: ${sideText(d)}"
}

/** Всего блинов каждого вида. */
val Gear.stock: List<Int> get() = plates.map { it.count }

/**
 * Все гантели, что собираются на грифе [handle] из блинов [free] (штук каждого вида на обе
 * стороны): стороны одинаковые, блины стороны влезают в [Handle.sleeveMm]. По весу, при равном —
 * меньше блинов.
 */
fun Gear.builds(handle: Int, free: List<Int> = stock): List<Dumbbell> {
    val sleeve = handles[handle].sleeveMm + 1e-6
    val out = mutableListOf<Dumbbell>()
    val side = IntArray(plates.size)
    fun go(i: Int, used: Double) {
        if (i == plates.size) {
            out += Dumbbell(handle, side.toList()); return
        }
        var k = 0
        while (2 * k <= free[i] && used + k * plates[i].thicknessMm <= sleeve) {
            side[i] = k
            go(i + 1, used + k * plates[i].thicknessMm)
            k++
        }
        side[i] = 0
    }
    go(0, 0.0)
    return out.sortedWith(compareBy({ grams(it) }, { it.plates }))
}

private fun fits(d: Dumbbell, free: List<Int>) = d.side.withIndex().all { (i, k) -> 2 * k <= free[i] }

private fun minus(free: List<Int>, d: Dumbbell) = free.mapIndexed { i, n -> n - 2 * d.side[i] }

private fun plus(free: List<Int>, d: Dumbbell) = free.mapIndexed { i, n -> n + 2 * d.side[i] }

/**
 * Веса до 0,5, которые собираются на грифе [handle] из всего набора: для каждого — лучшая сборка
 * (точный вес ближе к округлённому, потом меньше блинов).
 */
fun Gear.weights(handle: Int): List<Pair<Double, Dumbbell>> =
    builds(handle).groupBy { roundWeight(weight(it)) }
        .map { (w, ds) -> w to ds.minWith(closest(w)) }
        .sortedBy { it.first }

private fun Gear.closest(target: Double) =
    compareBy<Dumbbell>({ abs(grams(it) - grams(target)) }, { it.plates })

/** Грифы, что есть в наличии: с `count` 0 ничего не собрать. */
val Gear.present: List<Int> get() = handles.indices.filter { handles[it].count > 0 }

/** Ближайшие к [kg] веса, что собираются на каком-нибудь грифе: снизу и сверху (до 0,5). */
fun Gear.nearest(kg: Double): Pair<Double?, Double?> {
    val all = present.flatMap { h -> weights(h).map { it.first } }.distinct().sorted()
    val t = roundWeight(kg)
    return all.lastOrNull { it <= t } to all.firstOrNull { it >= t }
}

/** Перебранный блин на обе стороны — вполовину дешевле, чем открутить и закрутить быстрые замки. */
private const val PLATE_COST = 0.5

/** Сколько блинов из [stack] можно не снимать, чтобы вышли блины [side]: они сидят стопкой. */
private fun stay(stack: List<Int>, side: List<Int>): Int {
    val left = side.toMutableList()
    return stack.indexOfFirst { left[it]-- <= 0 }.let { if (it < 0) stack.size else it }
}

/**
 * Сколько блинов одной стороны пройдёт через руки, чтобы из [from] получить [to] (`null` — пустой
 * гриф). Блины сидят стопкой: чтобы сменить корневой, снимают и надевают обратно все, что снаружи;
 * добавить крайний — одно движение.
 */
fun Gear.moves(from: Dumbbell?, to: Dumbbell?): Int = beyond(from, to).size + beyond(to, from).size

/**
 * Надеть блины [to] на гриф, где [from]: что можно не снимать — остаётся, остальное сверху. [leaves] —
 * когда снимут [nth]-й блин вида: что раньше — ближе к замку, при равном — тяжёлые у рукояти.
 */
private fun Gear.settle(from: Dumbbell?, to: Dumbbell, leaves: (type: Int, nth: Int) -> Int = { _, _ -> 0 }): Dumbbell {
    val keep = from?.let(::stack).orEmpty().let { it.take(stay(it, to.side)) }
    val rest = fromRoot().flatMap { i -> (keep.count { it == i } until to.side[i]).map { i to it } }
        .sortedByDescending { (i, n) -> leaves(i, n) }
    val stack = keep + rest.map { it.first }
    return Dumbbell(to.handle, to.side, if (stack == heavyFirst(to.side)) emptyList() else stack)
}

/**
 * Собрать сразу несколько гантелей с весами [targets] (до 0,5) на грифах [slots] (вид каждого —
 * индекс в [handles]) из блинов [free]. Гантели могут быть разными: на один гриф можно повесить все
 * тяжёлые блины. Возвращает сборку для каждого веса по порядку и номер слота, или `null`, если
 * блинов или места не хватает. Гантели одного целевого веса всегда одинаковые: один вид грифа
 * и один набор блинов на сторону. Совпадение округлённых весов разных сборок парой не считается.
 * Из допустимых вариантов — точнее к цели, меньше блинов, [prefer] (цена сборки на слоте, не меньше нуля).
 * [accept] отбирает итог по тому, что осталось: блины и свободные грифы каждого вида.
 */
fun Gear.assemble(
    targets: List<Double>,
    slots: List<Int> = allSlots(),
    free: List<Int> = stock,
    prefer: (slot: Int, build: Dumbbell) -> Double = { _, _ -> 0.0 },
    accept: (free: List<Int>, freeHandles: List<Int>) -> Boolean = { _, _ -> true },
): List<Pair<Int, Dumbbell>>? = assemble(byWeight(slots), targets, slots, free, prefer, accept)

/** Сборки каждого грифа из [slots] по весам до 0,5, от точной к менее точной. */
private fun Gear.byWeight(slots: List<Int>): Map<Int, Map<Double, List<Dumbbell>>> = slots.distinct().associateWith { h ->
    builds(h).groupBy { roundWeight(weight(it)) }.mapValues { (w, ds) -> ds.sortedWith(closest(w)) }
}

private fun Gear.assemble(
    known: Map<Int, Map<Double, List<Dumbbell>>>,
    targets: List<Double>,
    slots: List<Int>,
    free: List<Int>,
    prefer: (slot: Int, build: Dumbbell) -> Double,
    accept: (free: List<Int>, freeHandles: List<Int>) -> Boolean = { _, _ -> true },
): List<Pair<Int, Dumbbell>>? {
    if (targets.size > slots.size) return null
    val goal = targets.map { roundWeight(it) }
    val byHandle = slots.distinct().associateWith { known.getValue(it) }
    val capacity = handles.indices.map { h -> slots.count { it == h } }
    val order = goal.indices.sortedByDescending { goal[it] }
    fun price(d: Dumbbell, t: Int) = abs(grams(d) - grams(goal[t])) / 1000.0 + d.plates * 0.01
    // Нижняя граница цены оставшихся гантелей: лучшая сборка каждой, будто блины не заняты
    val floor = DoubleArray(order.size + 1)
    for (n in order.indices.reversed()) {
        val t = order[n]
        floor[n] = floor[n + 1] + (byHandle.values.mapNotNull { m -> m[goal[t]]?.minOf { price(it, t) } }.minOrNull() ?: 0.0)
    }
    // Отсекаем состояния, из которых даже без требования одинаковости не собрать остаток.
    // Симметрию пары проверяет go; здесь грифы одного вида взаимозаменяемы.
    val memo = HashMap<Triple<Int, List<Int>, List<Int>>, Boolean>()
    fun feasible(n: Int, free: List<Int>, busy: List<Int>): Boolean {
        if (n == order.size) return accept(free, handles.indices.map { handles[it].count - busy[it] })
        val key = Triple(n, free, busy)
        memo[key]?.let { return it }
        val t = order[n]
        val ok = byHandle.any { (h, m) ->
            busy[h] < capacity[h] && m[goal[t]].orEmpty().any { d ->
                fits(d, free) && feasible(n + 1, minus(free, d), busy.bump(h))
            }
        }
        memo[key] = ok
        return ok
    }
    var best: List<Pair<Int, Dumbbell>>? = null
    var bestCost = Double.MAX_VALUE
    val pick = arrayOfNulls<Pair<Int, Dumbbell>>(goal.size)
    val used = BooleanArray(slots.size)
    // Ветка идёт дальше, только если из неё есть сборка, — перебор не тонет в тупиках
    fun go(n: Int, free: List<Int>, busy: List<Int>, cost: Double) {
        if (cost + floor[n] >= bestCost) return
        if (n == order.size) {
            best = pick.map { it!! }; bestCost = cost; return
        }
        val t = order[n]
        val twin = order.take(n).firstOrNull { goal[it] == goal[t] }?.let { pick[it]!!.second }
        val tried = mutableSetOf<Pair<Dumbbell, Double>>()
        for (s in slots.indices) {
            if (used[s]) continue
            val h = slots[s]
            if (twin != null && h != twin.handle) continue
            for (d in byHandle.getValue(h)[goal[t]].orEmpty()) {
                if (twin != null && d != twin) continue
                if (!fits(d, free)) continue
                val extra = prefer(s, d)
                // Одинаковые свободные грифы с одной ценой взаимозаменяемы: пробуем один из них
                if (!tried.add(d to extra) || cost + price(d, t) + extra + floor[n + 1] >= bestCost) continue
                val rest = minus(free, d)
                val next = busy.bump(h)
                if (!feasible(n + 1, rest, next)) continue
                used[s] = true
                pick[t] = s to d
                go(n + 1, rest, next, cost + price(d, t) + extra)
                used[s] = false
            }
        }
    }
    if (feasible(0, free, List(handles.size) { 0 })) go(0, free, List(handles.size) { 0 }, 0.0)
    return best
}

private fun Gear.allSlots() = handles.indices.flatMap { h -> List(handles[h].count) { h } }

/** Слоты подхода: повторяющийся вес берётся только из одинаковых сборок. */
private fun Gear.matchingSlots(weights: List<Double>, rig: List<Dumbbell?>): List<Int>? {
    val groups = weights.groupingBy(::roundWeight).eachCount()
    val selected = groups.mapValues { (w, count) ->
        rig.indices.filter { s -> rig[s]?.let { roundWeight(weight(it)) } == w }
            .groupBy { rig[it]?.set }
            .values.firstOrNull { it.size >= count }?.take(count)?.toMutableList() ?: return null
    }
    return weights.map { selected.getValue(roundWeight(it)).removeAt(0) }
}

private fun List<Int>.bump(i: Int) = mapIndexed { k, n -> if (k == i) n + 1 else n }

/** Гантели и груз сразу: [pack] — из того, что не ушло на гантели, `null` — не собрать. */
data class Setup(val dumbbells: List<Pair<Int, Dumbbell>>, val pack: Pack?)

/**
 * Собрать гантели [targets] на грифах [slots] и груз [load] из всего набора. Из сборок гантелей —
 * лучшая из тех, что оставляют на груз; таких нет — лучшая без груза. `null` — не собрать гантели.
 * [rig] — что сейчас на грифах набора: из сборок одного веса берётся та, где меньше перебирать блины на
 * всех гантелях вместе; грифы тогда — любые из набора тех видов, что в [slots].
 */
fun Gear.setup(targets: List<Double>, load: Double?, slots: List<Int> = allSlots(), rig: List<Dumbbell?> = emptyList()): Setup? {
    // У каждой гантели свой гриф из [rig]: одна готовая сборка не делает даровой вторую
    val bars = allSlots().withIndex().filter { it.value in slots }.map { it.index }.takeIf { on -> on.any { rig.getOrNull(it) != null } }
    val stacks = bars?.map { s -> rig.getOrNull(s)?.let(::stack).orEmpty() }
    val kinds = bars?.map { allSlots()[it] } ?: slots
    val prefer = { k: Int, d: Dumbbell -> stacks?.get(k)?.let { PLATE_COST * (it.size + d.plates - 2 * stay(it, d.side)) } ?: 0.0 }
    if (load == null) return assemble(targets, kinds, prefer = prefer)?.let { Setup(it, null) }
    val withLoad = assemble(targets, kinds, prefer = prefer, accept = { free, hs -> pack(load, free, hs) != null })
    val dumbbells = withLoad ?: return assemble(targets, kinds, prefer = prefer)?.let { Setup(it, null) }
    return Setup(dumbbells, packRemaining(load, dumbbells.map { it.second }))
}

/** Утяжелитель из остатка после именно этих гантелей, в том числе сборок из плана. */
fun Gear.packRemaining(target: Double, dumbbells: List<Dumbbell>): Pack? {
    val free = dumbbells.fold(stock, ::minus)
    val hs = handles.indices.map { h -> handles[h].count - dumbbells.count { it.handle == h } }
    return pack(target, free, hs)
}

/**
 * Что нужно у одного подхода плана: гантели [weights] (до 0,5), по одной на снаряд, и груз [load]
 * без грифа в руках — рюкзак на подтягиваниях, вес на бёдрах в мосте. [itemId], [block] и [pass]
 * — чей это подход: упражнение блока, номер блока и проход с нуля.
 */
data class DumbbellNeed(
    val exerciseId: Uuid?,
    val at: String,
    val weights: List<Double> = emptyList(),
    val load: Double? = null,
    val itemId: Uuid? = null,
    val block: Int = 0,
    val pass: Int = 0,
)

/**
 * Гантели и груз по ходу плана: блок за блоком, проход за проходом, упражнение за упражнением.
 * Подход с весом даёт [Exercise.implements] гантелей этого веса, с `extraWeight` — груз.
 */
fun PlanBody.dumbbellNeeds(implements: (Uuid) -> Int, name: (Uuid) -> String?): List<DumbbellNeed> =
    needs(blocks.map { b -> NeedBlock(b.role, b.title, b.items.map { NeedItem(it.id, it.exerciseId, it.sets) }) }, implements, name)

/** То же по раскладке тренировки; убранные упражнения не в счёт. */
fun WorkoutLayout.dumbbellNeeds(implements: (Uuid) -> Int, name: (Uuid) -> String?): List<DumbbellNeed> =
    needs(
        blocks.map { b -> NeedBlock(b.role, b.title, b.items.filterNot { it.removed }.map { NeedItem(it.id, it.exerciseId, it.sets) }) },
        implements, name,
    )

/** Сборки идущей тренировки: правки, прошлые значения и дополнительные подходы — как в полях UI. */
fun Session.dumbbellNeeds(implements: (Uuid) -> Int, name: (Uuid) -> String?): List<DumbbellNeed> =
    passes().flatMapIndexed { bi, bp ->
        val rows = bp.items.flatMap { bp.rows(it) }.sortedBy { it.setNo }
        val passes = rows.maxOfOrNull { it.setNo } ?: 0
        val title = bp.block.title ?: when (bp.block.role) {
            BlockRole.WARMUP -> "Разминка"
            BlockRole.COOLDOWN -> "Заминка"
            else -> "Блок ${bi + 1}"
        }
        rows.mapNotNull { row ->
            val values = row.values(previous)
            val type = row.fact?.recordType ?: row.item.recordType
            val weight = values.weight?.takeIf { type.usesWeight && it > 0 }
            val load = values.extraWeight?.takeIf { type.usesExtraWeight && it > 0 }
            if (weight == null && load == null) return@mapNotNull null
            DumbbellNeed(
                row.item.exerciseId,
                (name(row.item.exerciseId) ?: title) + if (passes > 1) " · ${row.setNo}-й проход" else "",
                if (weight == null) emptyList() else List(implements(row.item.exerciseId).coerceAtLeast(1)) { roundWeight(weight) },
                load?.let(::roundWeight), row.item.id, bi, row.setNo - 1,
            )
        }
    }

private class NeedItem(val id: Uuid, val exerciseId: Uuid, val sets: List<TargetSet>)

private class NeedBlock(val role: BlockRole, val title: String?, val items: List<NeedItem>)

private fun needs(blocks: List<NeedBlock>, implements: (Uuid) -> Int, name: (Uuid) -> String?): List<DumbbellNeed> =
    blocks.withIndex().flatMap { (bi, b) ->
        val passes = b.items.maxOfOrNull { it.sets.size } ?: 0
        val title = b.title ?: when (b.role) {
            BlockRole.WARMUP -> "Разминка"
            BlockRole.COOLDOWN -> "Заминка"
            else -> "Блок ${bi + 1}"
        }
        (0 until passes).flatMap { p ->
            b.items.mapNotNull { item ->
                val set = item.sets.getOrNull(p) ?: return@mapNotNull null
                val w = set.weight?.takeIf { it > 0 }
                val load = set.extraWeight?.takeIf { it > 0 }
                if (w == null && load == null) return@mapNotNull null
                val label = (name(item.exerciseId) ?: title) + if (passes > 1) " · ${p + 1}-й проход" else ""
                DumbbellNeed(
                    item.exerciseId, label,
                    weights = if (w == null) emptyList() else List(implements(item.exerciseId).coerceAtLeast(1)) { roundWeight(w) },
                    load = load?.let { roundWeight(it) },
                    itemId = item.id, block = bi, pass = p,
                )
            }
        }
    }

/** Груз без сборки: блины поштучно, пустые грифы, [Gear.loose] — штук каждого вида. */
data class Pack(val plates: List<Int>, val handles: List<Int>, val loose: List<Int>) {
    val items: Int get() = plates.sum() + handles.sum() + loose.sum()
}

private fun Gear.grams(p: Pack): Int =
    p.plates.withIndex().sumOf { (i, k) -> k * grams(plates[i].weight) } +
        p.handles.withIndex().sumOf { (i, k) -> k * grams(handles[i].weight) } +
        p.loose.withIndex().sumOf { (i, k) -> k * grams(loose[i].weight) }

/** Точный вес груза, кг. */
fun Gear.weight(p: Pack): Double = grams(p) / 1000.0

/** Состав утяжелителя: количество, надпись, материал и фактический вес каждого вида блинов. */
fun Gear.packText(p: Pack): String {
    val parts = listOfNotNull(
        p.plates.withIndex().filter { it.value > 0 }.sortedByDescending { plates[it.index].weight }
            .joinToString("; ") { (i, k) ->
                val plate = plates[i]
                val material = plate.material?.takeIf { it.isNotBlank() } ?: "материал не указан"
                "$k× блин ${plate.label}, $material (по ${kg(plate.weight)} кг)"
            }.ifEmpty { null },
        p.handles.withIndex().filter { it.value > 0 }
            .joinToString(", ") { (i, k) -> (if (k > 1) "$k× " else "") + handles[i].name }.ifEmpty { null },
        p.loose.withIndex().filter { it.value > 0 }
            .joinToString(", ") { (i, k) -> (if (k > 1) "$k× " else "") + loose[i].name }.ifEmpty { null },
    )
    val w = weight(p)
    val exact = if (roundWeight(w) == w) kg(w) else "${kg(w)} (~${kg(roundWeight(w))})"
    return parts.joinToString(", ").ifEmpty { "пусто" } + " — $exact кг"
}

/**
 * Груз весом [target] (до 0,5) из свободного: блинов [freePlates], пустых грифов [freeHandles],
 * [Gear.loose] [freeLoose]. Точнее к цели, при равном — меньше предметов. `null` — не собрать.
 */
fun Gear.pack(
    target: Double,
    freePlates: List<Int> = stock,
    freeHandles: List<Int> = handles.map { it.count },
    freeLoose: List<Int> = loose.map { it.count },
): Pack? {
    val goal = roundWeight(target)
    val goalG = grams(goal)
    val cap = goalG + 250
    class St(val items: Int, val p: IntArray, val h: IntArray, val l: IntArray)
    // Каждая штука — отдельно: рюкзак набирается поштучно, без пар и без места на грифе
    val units = freePlates.withIndex().flatMap { (i, n) -> List(n.coerceAtLeast(0)) { Triple(0, i, grams(plates[i].weight)) } } +
        freeHandles.withIndex().flatMap { (i, n) -> List(n.coerceAtLeast(0)) { Triple(1, i, grams(handles[i].weight)) } } +
        freeLoose.withIndex().flatMap { (i, n) -> List(n.coerceAtLeast(0)) { Triple(2, i, grams(loose[i].weight)) } }
    val dp = HashMap<Int, St>()
    dp[0] = St(0, IntArray(plates.size), IntArray(handles.size), IntArray(loose.size))
    for ((kind, i, g) in units) {
        // Снимок парами: на Wasm запись HashMap ломается, если карту поменяли после её получения
        for ((sum, st) in dp.map { it.key to it.value }) {
            val ns = sum + g
            if (ns > cap) continue
            val cur = dp[ns]
            if (cur != null && cur.items <= st.items + 1) continue
            val p = st.p.copyOf()
            val h = st.h.copyOf()
            val l = st.l.copyOf()
            when (kind) {
                0 -> p[i]++
                1 -> h[i]++
                else -> l[i]++
            }
            dp[ns] = St(st.items + 1, p, h, l)
        }
    }
    val best = dp.entries.filter { roundWeight(it.key / 1000.0) == goal }
        .minWithOrNull(compareBy({ abs(it.key - goalG) }, { it.value.items })) ?: return null
    return Pack(best.value.p.toList(), best.value.h.toList(), best.value.l.toList())
}

/**
 * Веса груза (до 0,5), что собираются рядом с [count] гантелями веса [weight] на грифе [handle];
 * [count] 0 — весь набор свободен. Для [setup] с теми же гантелями каждый из них собирается.
 */
fun Gear.loads(handle: Int = 0, weight: Double = 0.0, count: Int = 0): List<Double> {
    val all = plates.map { grams(it.weight) } + handles.map { grams(it.weight) } + loose.map { grams(it.weight) }
    // Веса кратны общему делителю (обычно 50 г) — суммы помещаются в короткий массив
    val unit = all.fold(0) { a, b -> gcd(a, b) }
    if (unit == 0) return emptyList()
    val rests = if (count == 0) listOf(stock) else builds(handle)
        .filter { d -> roundWeight(weight(d)) == roundWeight(weight) && d.side.withIndex().all { (i, k) -> 2 * k * count <= stock[i] } }
        .map { d -> (1..count).fold(stock) { f, _ -> minus(f, d) } }
    return rests.flatMap { free ->
        val counts = free + handles.mapIndexed { h, x -> if (h == handle) x.count - count else x.count } + loose.map { it.count }
        val sums = BooleanArray(all.indices.sumOf { all[it] * counts[it] } / unit + 1)
        sums[0] = true
        for (i in all.indices) repeat(counts[i]) {
            val step = all[i] / unit
            for (s in sums.lastIndex downTo step) if (sums[s - step]) sums[s] = true
        }
        sums.indices.filter { sums[it] }.map { roundWeight(it * unit / 1000.0) }.distinct()
    }.distinct().filter { it > 0 }.sorted()
}

private fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)

/** Перестановка: гриф [slot] был [from], стал [to] (`null` — пустой). */
data class Rebuild(val slot: Int, val from: Dumbbell?, val to: Dumbbell?)

/**
 * Шаг: перед подходом [need] переставить [changes] и, если [repack], собрать груз [pack]
 * (`null` — разобрать). Первый шаг — что собрать в начале.
 */
data class GearStep(
    val need: DumbbellNeed?,
    val changes: List<Rebuild>,
    val repack: Boolean = false,
    val pack: Pack? = null,
)

/**
 * Сборки по ходу плана. [steps] — первый «Начало», дальше перестановки; [quickChanges] и
 * [slowChanges] — сколько раз перебирали быстрые и долгие грифы после начала, [packChanges] —
 * груз; [missing] — подходы, чьи веса не собираются вовсе; [plateMoves] — сколько блинов снять и
 * надеть после начала, с обеих сторон, вместе с внешними, что мешают добраться до корневых.
 */
data class GearPlan(
    val steps: List<GearStep>,
    val quickChanges: Int,
    val slowChanges: Int,
    val packChanges: Int,
    val missing: List<DumbbellNeed>,
    val plateMoves: Int = 0,
)

/**
 * Груз от стольких кг — одна гантель (поперёк бёдер в мосте), россыпью блинов — только если такую
 * не собрать. Легче — рюкзак: набирается поштучно из свободного.
 */
const val DUMBBELL_LOAD = 10.0

/** Открутить и закрутить замки грифа вида [handle]. */
private fun Gear.lockCost(handle: Int) = if (handles[handle].quick) 1.0 else 6.0

/** Перебор блинов стороны: порядок — тяжёлые у рукояти ([root]), `null` — будто нужный всегда снаружи. */
private class PlateWork(private val root: List<Int>?) {
    fun moves(from: Dumbbell?, to: Dumbbell?): Int {
        var stay = 0
        for (i in root ?: (from ?: to)?.side?.indices?.toList().orEmpty()) {
            val a = from?.side?.get(i) ?: 0
            val b = to?.side?.get(i) ?: 0
            stay += minOf(a, b)
            if (root != null && a != b) break
        }
        return (from?.plates ?: 0) + (to?.plates ?: 0) - 2 * stay
    }
}

/**
 * Расписать гантели и груз по ходу плана так, чтобы перебирать поменьше, а долгие грифы — реже
 * быстрых. Цена перестановки — замки грифа и каждый блин, что пройдёт через руки ([moves]).
 * Расчёт жадный, поэтому их несколько: с разным числом подходов, собранных в «Начале», с оглядкой на
 * следующий вес или без неё, с разной оценкой порядка блинов. Каждому расставляем блины ([arrange]) и
 * берём тот, где собрано всё и работы меньше.
 */
fun Gear.schedule(needs: List<DumbbellNeed>): GearPlan {
    val known = byWeight(allSlots())
    fun cost(p: GearPlan) = p.plateMoves / 2 * PLATE_COST + p.steps.drop(1).sumOf { step ->
        (if (step.repack) 0.5 else 0.0) + step.changes.sumOf { lockCost((it.to ?: it.from!!).handle) }
    }
    val sizes = needs.map { it.weights }.filter { it.isNotEmpty() }.distinct().size.coerceIn(1, 4)
    var best: GearPlan? = null
    var bestCost = Double.MAX_VALUE
    for (work in listOf(PlateWork(fromRoot()), PlateWork(null))) for (early in listOf(Int.MAX_VALUE) + (1 until sizes)) for (ahead in listOf(false, true)) {
        val plan = arrange(schedule(needs, known, work, early, ahead))
        val c = plan.missing.size * 1000 + cost(plan)
        if (c < bestCost - 1e-9) {
            best = plan
            bestCost = c
        }
        if (c == 0.0) return plan
    }
    return best!!
}

/**
 * Порядок блинов на грифах: у рукояти — то, что дольше не снимать, у замка — что скоро уйдёт. Парные
 * гантели, собранные вместе, — в одном порядке, даже если дальше их ждёт разное.
 */
private fun Gear.arrange(plan: GearPlan): GearPlan {
    val rig = HashMap<Int, Dumbbell?>()
    val steps = plan.steps.mapIndexed { n, step ->
        fun leaves(slot: Int, type: Int, nth: Int): Int {
            for (k in n + 1 until plan.steps.size) {
                val c = plan.steps[k].changes.firstOrNull { it.slot == slot } ?: continue
                if ((c.to?.side?.get(type) ?: 0) <= nth) return k
            }
            return plan.steps.size
        }
        val placed = step.changes.groupBy { rig[it.slot] to it.to }.flatMap { (ft, same) ->
            val to = ft.second?.let { d -> settle(ft.first, d) { type, nth -> same.sumOf { leaves(it.slot, type, nth) } } }
            same.map { it.slot to to }
        }.toMap()
        step.copy(changes = step.changes.map { c -> Rebuild(c.slot, rig[c.slot], placed[c.slot]).also { rig[c.slot] = it.to } })
    }
    return plan.copy(steps = steps, plateMoves = 2 * steps.drop(1).sumOf { s -> s.changes.sumOf { moves(it.from, it.to) } })
}

/**
 * Один жадный расчёт. В начале собираем сразу столько первых подходов, сколько влезет, но не больше
 * [early] разных. Дальше: у подхода уже есть нужное — ничего не трогаем; нет — пересобираем самое
 * дешёвое: быстрый гриф дешевле долгого, крайний блин — корневого, груз — грифа, то, что нужно
 * дальше, дороже. Всё, что собирается из свободного до первой перестановки, — тоже в «Начало».
 * [work] — во что обходится перебрать блины; [ahead] — из сборок одного веса брать ту, что ближе к
 * следующему весу: чтобы корень остался.
 */
private fun Gear.schedule(
    needs: List<DumbbellNeed>,
    known: Map<Int, Map<Double, List<Dumbbell>>>,
    work: PlateWork,
    early: Int,
    ahead: Boolean,
): GearPlan {
    val slots = allSlots()
    val state = arrayOfNulls<Dumbbell>(slots.size)
    var packed: Pack? = null
    val start = mutableListOf<Rebuild>()
    var startPack: Pack? = null
    val steps = mutableListOf<GearStep>()
    val missing = mutableListOf<DumbbellNeed>()
    var quick = 0
    var slow = 0
    var packs = 0
    // Гриф, которым уже работали в каком-то подходе: его пересборка — перестановка, а не «Начало»
    val used = BooleanArray(slots.size)
    fun changeCost(s: Int) = lockCost(slots[s])
    fun rounded(d: Dumbbell?) = d?.let { roundWeight(weight(it)) }
    // Далеко ли от сборки до веса [next] на том же грифе: вполцены — перестановка ещё впереди
    fun toward(next: Double?): (Dumbbell) -> Double {
        if (!ahead || next == null) return { 0.0 }
        val seen = HashMap<Dumbbell, Double>()
        return { d -> seen.getOrPut(d) { PLATE_COST / 2 * (known.getValue(d.handle)[next].orEmpty().minOfOrNull { work.moves(d, it) } ?: 0) } }
    }
    /** Первый вес гантели из [later], которого нет среди [have]; тяжёлый груз — тоже гантель. */
    fun nextWeight(later: List<DumbbellNeed>, have: Collection<Double?>) =
        later.firstNotNullOfOrNull { n -> (n.weights + listOfNotNull(n.load?.takeIf { it >= DUMBBELL_LOAD })).firstOrNull { it !in have } }

    // Начало: частые веса — на долгие грифы, редкие — на быстрые: их и будем перебирать
    val freq = needs.flatMap { it.weights }.groupingBy { it }.eachCount()
    var union = emptyList<Double>()
    var grown = 0
    for (need in needs) {
        val more = need.weights.groupingBy { it }.eachCount()
        val have = union.groupingBy { it }.eachCount()
        val next = union + more.flatMap { (w, n) -> List((n - (have[w] ?: 0)).coerceAtLeast(0)) { w } }
        if (next.size == union.size) continue
        if (grown == early) break
        val far = toward(nextWeight(needs, next))
        val got = assemble(known, next, slots, stock, prefer = { s, d ->
            far(d) + if (handles[slots[s]].quick) 0.0 else 0.3 / (freq[rounded(d)] ?: 1)
        }) ?: break
        union = next
        grown++
        state.fill(null)
        for ((s, d) in got) state[s] = d
    }
    slots.indices.forEach { s -> state[s]?.let { start += Rebuild(s, null, it) } }

    for ((i, need) in needs.withIndex()) {
        val later = needs.drop(i + 1)
        val laterWeights = later.flatMap { it.weights }.toSet()
        val laterLoads = later.mapNotNull { it.load }.toSet()
        val beforeChanges = steps.isEmpty()
        fun freePlates() = (state.filterNotNull().fold(stock) { f, d -> minus(f, d) })
            .mapIndexed { k, n -> n - (packed?.plates?.get(k) ?: 0) }
        // Пустые грифы, что не лежат в рюкзаке
        fun emptySlots(): List<Int> {
            val inPack = (packed?.handles ?: List(handles.size) { 0 }).toMutableList()
            return slots.indices.filter { s -> state[s] == null && (inPack[slots[s]]-- <= 0) }
        }
        fun loss(s: Int) = changeCost(s) + if (rounded(state[s]) in laterWeights || rounded(state[s]) in laterLoads) changeCost(s) else 0.0
        val packLoss = 0.5 + if (packed != null && roundWeight(weight(packed)) in laterLoads) 0.5 else 0.0

        val changes = mutableListOf<Rebuild>()
        var repack = false

        // Собрать [lacking] на пустые грифы, грифы из рюкзака и снятые с гантелей, кроме [taken].
        // Есть [load] — только так, чтобы из оставшегося (свободное и весь рюкзак) собрался и груз
        fun dumbbells(lacking: List<Double>, taken: BooleanArray, load: Double?): Boolean {
            var best: Triple<List<Pair<Int, Dumbbell>>, List<Int>, Boolean>? = null
            var bestCost = Double.MAX_VALUE
            val clearable = slots.indices.filter { !taken[it] && state[it] != null }
            val far = toward(nextWeight(later, lacking + state.map { rounded(it) }))
            for (cleared in subsets(clearable)) for (unpack in listOfNotNull(false, if (packed != null) true else null)) {
                val clearCost = cleared.sumOf { loss(it) } + if (unpack) packLoss else 0.0
                if (clearCost >= bestCost) continue
                val empties = emptySlots() + if (unpack) slots.indices.filter { state[it] == null } - emptySlots().toSet() else emptyList()
                val usable = empties + cleared
                if (usable.size < lacking.size) continue
                var free = cleared.fold(freePlates()) { f, s -> plus(f, state[s]!!) }
                if (unpack) free = free.mapIndexed { k, n -> n + packed!!.plates[k] }
                // Пустой гриф до первой перестановки собирается даром — уходит в «Начало». Если же
                // что-то снимаем, это уже перестановка, и пустой гриф — такая же работа
                val gratis = beforeChanges && cleared.isEmpty() && !unpack
                // Снятый гриф, что останется пустым, всё равно разбирают: на нём и собирать выгоднее
                val strip = cleared.maxOfOrNull { state[it]!!.plates } ?: 0
                // Грифы под гантелями, которые остаются как есть: в рюкзак их не взять
                val kept = handles.indices.map { h -> slots.indices.count { k -> slots[k] == h && state[k] != null && k !in cleared } }
                val got = assemble(known, lacking, usable.map { slots[it] }, free, prefer = { k, d ->
                    val s = usable[k]
                    val now = state[s]
                    far(d) + when {
                        now != null -> PLATE_COST * (strip - now.plates + work.moves(now, d)) // замки — в clearCost
                        gratis -> if (!handles[slots[s]].quick && rounded(d) !in laterWeights) 0.3 else 0.0
                        else -> PLATE_COST * strip + changeCost(s) + PLATE_COST * d.plates
                    }
                }, accept = { f, hs ->
                    load == null || pack(
                        load,
                        if (unpack) f else f.mapIndexed { k, n -> n + (packed?.plates?.get(k) ?: 0) },
                        handles.indices.map { h -> hs[h] - kept[h] },
                    ) != null
                }) ?: continue
                val left = cleared - got.map { (k, _) -> usable[k] }.toSet()
                val cost = clearCost + PLATE_COST * left.sumOf { state[it]!!.plates } + got.sumOf { (k, d) ->
                    val s = usable[k]
                    if (state[s] == null && gratis) 0.0
                    else (if (state[s] == null) changeCost(s) else 0.0) + PLATE_COST * work.moves(state[s], d)
                }
                if (cost < bestCost) {
                    bestCost = cost
                    best = Triple(got.map { (k, d) -> usable[k] to d }, cleared, unpack)
                }
            }
            val (built, cleared, unpack) = best ?: return false
            for ((s, d) in built) {
                if (state[s] != d) changes += Rebuild(s, state[s], d)
                taken[s] = true
            }
            for (s in cleared) if (built.none { it.first == s }) changes += Rebuild(s, state[s], null)
            changes.forEach { state[it.slot] = it.to }
            if (unpack) {
                packed = null
                repack = true
            }
            return true
        }

        // Груз: подходит гантель, что уже собрана, или то, что в рюкзаке; иначе — собрать заново
        fun loadUp(taken: BooleanArray): Boolean {
            val load = need.load ?: return true
            if (slots.indices.any { !taken[it] && rounded(state[it]) == load } || packed?.let { roundWeight(weight(it)) } == load) return true
            if (load >= DUMBBELL_LOAD && dumbbells(listOf(load), taken, null)) return true
            var best: Pair<Pack, List<Int>>? = null
            var bestCost = Double.MAX_VALUE
            val clearable = slots.indices.filter { !taken[it] && state[it] != null }
            for (cleared in subsets(clearable)) {
                val cost = cleared.sumOf { loss(it) + PLATE_COST * state[it]!!.plates } + if (packed != null) packLoss else 0.5
                if (cost >= bestCost) continue
                val plates0 = cleared.fold(freePlates()) { f, s -> plus(f, state[s]!!) }
                    .mapIndexed { k, n -> n + (packed?.plates?.get(k) ?: 0) }
                val hs = handles.indices.map { h ->
                    slots.indices.count { slots[it] == h && (state[it] == null || it in cleared) }
                }
                val p = pack(load, plates0, hs) ?: continue
                bestCost = cost
                best = p to cleared
            }
            val (p, cleared) = best ?: return false
            for (s in cleared) {
                changes += Rebuild(s, state[s], null)
                state[s] = null
            }
            packed = p
            repack = true
            return true
        }

        // Пару сохраняем только целиком и с одинаковыми сборками; иначе пересобираем обе.
        val taken = BooleanArray(slots.size)
        val lacking = need.weights.groupingBy(::roundWeight).eachCount().flatMap { (w, count) ->
            val group = List(count) { w }
            val found = matchingSlots(group, state.toList())
            found?.forEach { taken[it] = true }
            if (found == null) group else emptyList()
        }
        val stateBefore = state.copyOf()
        val packedBefore = packed
        val built = lacking.isEmpty() || dumbbells(lacking, taken, null)
        var failed = !built || !loadUp(taken)
        // Груз не вышел из того, что оставили гантели, — пересобрать гантели подхода с оглядкой на
        // груз. Не вышло и так — остаётся первая попытка: гантели есть, груза нет
        if (built && failed) {
            val stateFirst = state.copyOf()
            val packedFirst = packed
            val changesFirst = changes.toList()
            val repackFirst = repack
            stateBefore.copyInto(state)
            packed = packedBefore
            changes.clear()
            repack = false
            val again = BooleanArray(slots.size)
            if (dumbbells(need.weights, again, need.load) && loadUp(again)) failed = false else {
                stateFirst.copyInto(state)
                packed = packedFirst
                changes.clear()
                changes += changesFirst
                repack = repackFirst
            }
        }
        if (failed) missing += need
        // Один гриф мог смениться дважды: сняли ради гантели подхода, потом собрали на нём груз
        val merged = changes.groupBy { it.slot }.map { (s, cs) -> Rebuild(s, cs.first().from, cs.last().to) }.filter { it.from != it.to }
            .sortedBy { it.to == null } // сначала что собрать, потом с чего взяли блины
        changes.clear()
        changes += merged
        // Гантели пересобраны, а груз не вышел — перестановка всё равно была: записываем её
        if (changes.isNotEmpty() || repack) {
            // До первой перестановки гриф, которым ещё не работали, пересобирается даром: это «Начало»
            if (beforeChanges && changes.all { it.from == null || !used[it.slot] } && (!repack || startPack == null)) {
                for (c in changes) {
                    start.removeAll { it.slot == c.slot }
                    if (c.to != null) start += Rebuild(c.slot, null, c.to)
                }
                if (repack) startPack = packed
            } else {
                steps += GearStep(need, changes, repack, packed)
                changes.map { it.slot }.distinct().forEach { if (handles[slots[it]].quick) quick++ else slow++ }
                if (repack) packs++
            }
        }
        val mark = BooleanArray(slots.size)
        matchingSlots(need.weights, state.toList())?.forEach { mark[it] = true; used[it] = true }
        // Собранная гантель тоже бывает утяжелителем: после такого подхода её нельзя менять задним числом.
        need.load?.let { load ->
            slots.indices.firstOrNull { !mark[it] && rounded(state[it]) == load }?.let { used[it] = true }
        }
    }
    return GearPlan(listOf(GearStep(null, start, startPack != null, startPack)) + steps, quick, slow, packs, missing)
}

/**
 * Подход [need] по ходу сборок: [step] — перестановка перед ним (`null` — ничего не трогать),
 * [rig] — что на грифах после неё (по грифам набора, `null` — пустой), [uses] — какими из них
 * подход работает, [pack] — собранный груз, [loadSlot] — гриф с гантелью, что служит грузом.
 */
data class GearMoment(
    val need: DumbbellNeed,
    val step: GearStep?,
    val rig: List<Dumbbell?>,
    val uses: List<Int>,
    val pack: Pack?,
    val loadSlot: Int? = null,
)

/** Следующий существующий невыполненный подход; удалённая строка уже не ждёт своей сборки. */
fun List<GearMoment>.nextUnfinished(passes: List<BlockPasses>): Int? = indexOfFirst { m ->
    val bp = passes.getOrNull(m.need.block) ?: return@indexOfFirst false
    val item = bp.items.firstOrNull { it.id == m.need.itemId } ?: return@indexOfFirst false
    bp.rows(item).any { it.setNo == m.need.pass + 1 && !it.done }
}.takeIf { it >= 0 }

/** Сборки [plan] подход за подходом: [needs] — те же, из которых [plan] посчитан. */
fun Gear.moments(needs: List<DumbbellNeed>, plan: GearPlan): List<GearMoment> {
    val rig = arrayOfNulls<Dumbbell>(allSlots().size)
    val first = plan.steps.firstOrNull { it.need == null }
    first?.changes?.forEach { rig[it.slot] = it.to }
    var pack = first?.pack
    return needs.map { need ->
        val step = plan.steps.firstOrNull { it.need === need }
        step?.changes?.forEach { rig[it.slot] = it.to }
        if (step?.repack == true) pack = step.pack
        val uses = matchingSlots(need.weights, rig.toList()).orEmpty()
        val loadSlot = need.load?.let { load ->
            rig.indices.firstOrNull { s -> s !in uses && rig[s]?.let { roundWeight(weight(it)) } == load }
        }
        GearMoment(need, step, rig.toList(), uses, pack, loadSlot)
    }
}

/** Гантель [to] на грифе, где сейчас [from] (`null` — пустой). */
data class Refit(val from: Dumbbell?, val to: Dumbbell)

/** Блины [plates], штук каждого вида, которые надо снять с гантели [donor]; `null` — взять из груза. */
data class PlateSource(val donor: Dumbbell?, val plates: List<Int>)

/** Как из того, что на грифах, получить нужные гантели; [sources] — откуда блины, если свободных мало. */
data class Refitting(val refits: List<Refit>, val sources: List<PlateSource>)

/**
 * Собрать [targets], когда на грифах [rig] (по грифам набора), а в рюкзаке [pack]: каждую — на своём
 * грифе, где перебирать меньше блинов ([moves]). У [Refit.to] — порядок, в котором блины сядут.
 */
fun Gear.refit(rig: List<Dumbbell?>, pack: Pack?, targets: List<Dumbbell>): Refitting {
    val slots = allSlots()
    // Порядок из плана — как есть; без него — поверх того, что на грифе можно не снимать
    fun on(s: Int, to: Dumbbell) = if (to.stack.isEmpty()) settle(rig[s], to) else to
    val taken = mutableSetOf<Int>()
    val refits = targets.map { to ->
        val slot = slots.indices.filter { slots[it] == to.handle && it !in taken }
            .minByOrNull { s -> moves(rig[s], on(s, to)) }
        slot?.let { taken += it }
        Refit(slot?.let { rig[it] }, slot?.let { on(it, to) } ?: to)
    }
    // Свободно: запас без остальных гантелей и груза; блины меняемых грифов — тоже под рукой
    val others = rig.filterIndexed { s, d -> d != null && s !in taken }.filterNotNull()
    val free = others.fold(stock) { f, d -> minus(f, d) }.mapIndexed { i, n -> n - (pack?.plates?.get(i) ?: 0) }
    val lack = plates.indices.map { i -> (targets.sumOf { 2 * it.side[i] } - free[i]).coerceAtLeast(0) }.toIntArray()
    fun take(donor: Dumbbell?, has: (Int) -> Int): PlateSource? {
        val got = plates.indices.map { i -> minOf(lack[i], has(i)).also { lack[i] -= it } }
        return PlateSource(donor, got).takeIf { got.any { it > 0 } }
    }
    val sources = listOfNotNull(pack?.let { p -> take(null) { p.plates[it] } }) + others.mapNotNull { d -> take(d) { 2 * d.side[it] } }
    return Refitting(refits, sources)
}

/** Подмножества по возрастанию размера: сначала пустое. */
private fun <T> subsets(xs: List<T>): List<List<T>> =
    (0 until (1 shl xs.size)).map { m -> xs.filterIndexed { i, _ -> m and (1 shl i) != 0 } }.sortedBy { it.size }

/** Что снять и что надеть на сторону, чтобы из [from] получить [to]: «снять 1,5, надеть 2,5 на сторону». */
fun Gear.diffText(from: Dumbbell?, to: Dumbbell?): String = listOfNotNull(
    beyond(from, to).takeIf { it.isNotEmpty() }?.let { "снять ${stackText(it)}" },
    beyond(to, from).takeIf { it.isNotEmpty() }?.let { "надеть ${stackText(it)}" },
).joinToString(", ").ifEmpty { "без изменений" } + " на сторону"

/** Шаги оборудования для плана (`body.equipment`): начало и каждая перестановка. */
fun Gear.equipmentSteps(plan: GearPlan): List<EquipmentStep> = plan.steps.mapNotNull { step ->
    val parts = if (step.need == null) {
        step.changes.mapNotNull { it.to }.sortedByDescending { weight(it) }.map { describe(it) }
    } else {
        step.changes.map { c ->
            val name = handles[c.to?.handle ?: c.from!!.handle].name
            val from = c.from?.let { kg(roundWeight(weight(it))) } ?: "пустой"
            val to = c.to?.let { kg(roundWeight(weight(it))) } ?: "пустой"
            "$name $from → $to: ${diffText(c.from, c.to)}"
        }
    }.groupingBy { it }.eachCount().map { (text, n) -> if (n > 1) "$n× $text" else text } +
        listOfNotNull(if (step.repack) "груз: " + (step.pack?.let { packText(it) } ?: "разобрать") else null)
    if (parts.isEmpty()) null else EquipmentStep(step.need?.exerciseId, step.need?.at ?: "Начало", parts.joinToString("; "))
}

/** Ошибки набора: пустые имена, неположительные веса и размеры, отрицательные штуки. Пусто — годен. */
fun Gear.problems(): List<String> = buildList {
    handles.forEachIndexed { i, h ->
        if (h.name.isBlank()) add("handles[$i].name — пусто")
        if (h.weight <= 0) add("handles[$i].weight — вес грифа с замками, кг, больше нуля")
        if (h.sleeveMm <= 0) add("handles[$i].sleeveMm — место под блины на сторону, мм, больше нуля")
        if (h.count < 0) add("handles[$i].count — штук, не меньше нуля")
    }
    plates.forEachIndexed { i, p ->
        if (p.label.isBlank()) add("plates[$i].label — надпись на блине, пусто")
        if (p.weight <= 0) add("plates[$i].weight — фактический вес, кг, больше нуля")
        if (p.thicknessMm <= 0) add("plates[$i].thicknessMm — толщина, мм, больше нуля")
        if (p.count < 0) add("plates[$i].count — штук, не меньше нуля")
    }
    loose.forEachIndexed { i, l ->
        if (l.name.isBlank()) add("loose[$i].name — пусто")
        if (l.weight <= 0) add("loose[$i].weight — вес, кг, больше нуля")
        if (l.count < 0) add("loose[$i].count — штук, не меньше нуля")
    }
    if (handles.size > 6 || handles.sumOf { it.count } > 8) add("грифов больше 8 — расчёт перестановок станет медленным")
}

/** Набор текстом — для `brief` и `gym gear get`. */
fun Gear.toText(): String = listOfNotNull(
    handles.takeIf { it.isNotEmpty() }?.joinToString("; ", "грифы: ") {
        "${it.name} ×${it.count} — ${kg(it.weight)} кг, ${kg(it.sleeveMm)} мм на сторону, " +
            if (it.quick) "блины меняются быстро" else "блины меняются долго"
    },
    plates.takeIf { it.isNotEmpty() }?.withIndex()?.joinToString("; ", "блины: ") { (i, p) ->
        "${plateName(i)} ×${p.count} — ${kg(p.weight)} кг, ${kg(p.thicknessMm)} мм"
    },
    loose.takeIf { it.isNotEmpty() }?.joinToString("; ", "груз без грифа: ") { "${it.name} ×${it.count} — ${kg(it.weight)} кг" },
    present.joinToString("; ", "собирается (до 0,5): ") { h ->
        val ws = weights(h).map { it.first }
        "${handles[h].name} ${ranges(ws)}"
    }.takeIf { present.isNotEmpty() },
).joinToString("\n")

/** «0,5; 2,5–9; 10–15» — подряд идущие через 0,5 веса одним отрезком. */
fun ranges(ws: List<Double>): String {
    if (ws.isEmpty()) return "ничего"
    val out = mutableListOf<String>()
    var a = ws[0]
    var b = ws[0]
    for (w in ws.drop(1)) {
        if (w - b <= 0.5 + 1e-9) b = w else {
            out += if (a == b) kg(a) else "${kg(a)}–${kg(b)}"
            a = w; b = w
        }
    }
    out += if (a == b) kg(a) else "${kg(a)}–${kg(b)}"
    return out.joinToString(", ")
}
