package train.core

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Маленькие наборы считаем полным перебором, независимо от алгоритмов Gear. */
class GearOracleTest {
    private val samples = listOf(
        Gear(),
        Gear(listOf(Handle("пустые", 0.5, 30.0, 2))),
        Gear(listOf(Handle("короткие", 0.5, 15.0, 2)), listOf(Plate("A", 1.0, 16.0, 4))),
        Gear(listOf(Handle("гриф", 0.25, 30.0, 2)), listOf(Plate("A", 0.5, 10.0, 3))),
        Gear(
            listOf(Handle("гриф", 0.5, 30.0, 2)),
            listOf(Plate("A", 0.75, 10.0, 4), Plate("B", 0.5, 15.0, 4)),
            listOf(Loose("груз", 1.0, 1), Loose("малый груз", 0.25, 1)),
        ),
        Gear(
            listOf(Handle("первый", 0.4, 30.0, 1), Handle("второй", 0.6, 20.0, 1, quick = true)),
            listOf(Plate("1", 1.05, 10.0, 4, "пластик"), Plate("1", 0.95, 20.0, 4, "металл")),
        ),
    ) + List(24) { seed ->
        val r = Random(seed)
        Gear(
            List(r.nextInt(1, 3)) { h -> Handle("гриф $h", listOf(0.25, 0.35, 0.5, 1.05)[r.nextInt(4)], r.nextInt(1, 6) * 10.0, r.nextInt(0, 3), quick = h == 1) },
            List(r.nextInt(1, 4)) { i -> Plate("блин $i", listOf(0.25, 0.45, 0.5, 0.75, 1.05)[r.nextInt(5)], r.nextInt(1, 4) * 10.0, r.nextInt(0, 5), if (i == 0) "пластик" else "металл") },
            listOf(Loose("груз", 0.5, r.nextInt(0, 2))),
        )
    }

    @Test
    fun assemblyMatchesIndependentEnumerationForSinglesPairsAndDifferentWeights() {
        for ((index, gear) in samples.withIndex()) {
            val oracle = Oracle(gear)
            val targets = (1..16).map { it * 0.5 }
            for (weight in targets) for (request in listOf(listOf(weight), listOf(weight, weight), listOf(weight, 0.5))) {
                val expected = oracle.rigs(request).firstOrNull()
                val actual = gear.assemble(request)
                val context = "набор $index, запрос $request"
                assertEquals(expected != null, actual != null, context)
                actual?.let {
                    assertEquals(it.size, it.map { pair -> pair.first }.distinct().size, context)
                    oracle.check(it.map { pair -> pair.second }, null, context)
                    assertEquals(request, it.map { pair -> bucket(oracle.weight(pair.second)) }, context)
                    request.indices.forEach { a -> request.indices.filter { b -> a < b && request[a] == request[b] }.forEach { b ->
                        assertEquals(it[a].second, it[b].second, context)
                    } }
                }
            }
        }
    }

    @Test
    fun packFindsClosestPossibleWeightWithoutInventingItems() {
        for ((index, gear) in samples.withIndex()) {
            val oracle = Oracle(gear)
            val possible = oracle.loads()
            for (target in (0..16).map { it * 0.5 }) {
                val expected = possible.filter { bucket(it.first) == target }
                    .minWithOrNull(compareBy({ abs(it.first - grams(target)) }, { it.second }))
                val actual = gear.pack(target)
                val context = "груз: набор $index, цель $target"
                assertEquals(expected != null, actual != null, context)
                actual?.let {
                    oracle.check(emptyList(), it, context)
                    val weight = oracle.weight(it)
                    assertEquals(target, bucket(weight), context)
                    assertEquals(abs(expected!!.first - grams(target)), abs(weight - grams(target)), context)
                    assertEquals(expected.second, it.plates.sum() + it.handles.sum() + it.loose.sum(), context)
                }
            }
        }
    }

    @Test
    fun setupReservesDumbbellsBeforePackingRemainingInventory() {
        for ((index, gear) in samples.take(6).withIndex()) {
            val oracle = Oracle(gear)
            for (weight in (1..10).map { it * 0.5 }) {
                val targets = listOf(weight, weight)
                val rigs = oracle.rigs(targets).toList()
                for (load in listOf(0.5, 1.5, 3.0)) {
                    val canPack = rigs.any { rig -> oracle.loads(rig).any { bucket(it.first) == load } }
                    val actual = gear.setup(targets, load)
                    val context = "набор $index, пара $weight, груз $load"
                    assertEquals(rigs.isNotEmpty(), actual != null, context)
                    actual?.let {
                        val rig = it.dumbbells.map { d -> d.second }
                        assertEquals(targets, rig.map { d -> bucket(oracle.weight(d)) }, context)
                        assertEquals(rig[0], rig[1], context)
                        oracle.check(rig, it.pack, context)
                        assertEquals(canPack, it.pack != null, context)
                        it.pack?.let { p -> assertEquals(load, bucket(oracle.weight(p)), context) }
                    }
                }
            }
        }
    }

    @Test
    fun schedulesPreserveInventoryAndPairIdentityOnDifferentGear() {
        for ((index, gear) in samples.withIndex()) {
            val oracle = Oracle(gear)
            val weights = (1..12).map { it * 0.5 }.filter { oracle.rigs(listOf(it, it)).any() }
            val needs = (weights + weights.reversed()).flatMap { w -> listOf(
                DumbbellNeed(null, "пара $w", listOf(w, w)),
                DumbbellNeed(null, "одна $w", listOf(w)),
            ) }
            val plan = gear.schedule(needs)
            assertTrue(plan.missing.isEmpty(), "набор $index: ${plan.missing}")
            gear.moments(needs, plan).forEach { moment ->
                val rig = moment.rig.filterNotNull()
                oracle.check(rig, moment.pack, "набор $index: ${moment.need.at}")
                assertEquals(moment.need.weights, moment.uses.map { bucket(oracle.weight(assertNotNull(moment.rig[it]))) })
                if (moment.uses.size == 2) assertEquals(moment.rig[moment.uses[0]], moment.rig[moment.uses[1]])
            }
        }
    }

    /** Не использует builds, weight, roundWeight, assemble или pack из production-кода. */
    private class Oracle(private val gear: Gear) {
        private val variants = gear.handles.indices.filter { gear.handles[it].count > 0 }.flatMap { h ->
            var sides = listOf(emptyList<Int>())
            for (plate in gear.plates) sides = sides.flatMap { side -> (0..plate.count / 2).map { side + it } }
            sides.filter { side -> side.indices.sumOf { i -> side[i] * gear.plates[i].thicknessMm } <= gear.handles[h].sleeveMm + 1e-6 }
                .map { Dumbbell(h, it) }
        }

        fun weight(d: Dumbbell) = grams(gear.handles[d.handle].weight) +
            d.side.indices.sumOf { i -> 2 * d.side[i] * grams(gear.plates[i].weight) }

        fun weight(p: Pack) = p.plates.indices.sumOf { p.plates[it] * grams(gear.plates[it].weight) } +
            p.handles.indices.sumOf { p.handles[it] * grams(gear.handles[it].weight) } +
            p.loose.indices.sumOf { p.loose[it] * grams(gear.loose[it].weight) }

        fun rigs(targets: List<Double>): Sequence<List<Dumbbell>> {
            fun enumerate(at: Int, chosen: List<Dumbbell>): Sequence<List<Dumbbell>> = sequence {
                if (at == targets.size) yield(chosen)
                else for (d in variants) {
                    if (bucket(weight(d)) != targets[at]) continue
                    if (targets.indices.take(at).any { targets[it] == targets[at] && chosen[it] != d }) continue
                    val next = chosen + d
                    if (available(next)) yieldAll(enumerate(at + 1, next))
                }
            }
            return enumerate(0, emptyList())
        }

        private fun available(rig: List<Dumbbell>) =
            gear.handles.indices.all { h -> rig.count { it.handle == h } <= gear.handles[h].count } &&
                gear.plates.indices.all { i -> rig.sumOf { 2 * it.side[i] } <= gear.plates[i].count }

        fun check(rig: List<Dumbbell>, pack: Pack?, context: String) {
            assertTrue(available(rig), context)
            rig.forEach { d ->
                assertTrue(d.side.all { it >= 0 }, context)
                assertTrue(d.side.indices.sumOf { d.side[it] * gear.plates[it].thicknessMm } <= gear.handles[d.handle].sleeveMm + 1e-6, context)
            }
            gear.handles.indices.forEach { h -> assertTrue(rig.count { it.handle == h } + (pack?.handles?.get(h) ?: 0) <= gear.handles[h].count, context) }
            gear.plates.indices.forEach { i -> assertTrue(rig.sumOf { 2 * it.side[i] } + (pack?.plates?.get(i) ?: 0) <= gear.plates[i].count, context) }
            pack?.let {
                assertTrue((it.plates + it.handles + it.loose).all { n -> n >= 0 }, context)
                gear.loose.indices.forEach { i -> assertTrue(it.loose[i] <= gear.loose[i].count, context) }
            }
        }

        /** Полный перебор подмножеств отдельных свободных предметов; второй компонент — число вещей. */
        fun loads(rig: List<Dumbbell> = emptyList()): List<Pair<Int, Int>> {
            val units = gear.plates.flatMapIndexed { i, p -> List(p.count - rig.sumOf { 2 * it.side[i] }) { grams(p.weight) } } +
                gear.handles.flatMapIndexed { h, handle -> List(handle.count - rig.count { it.handle == h }) { grams(handle.weight) } } +
                gear.loose.flatMap { l -> List(l.count) { grams(l.weight) } }
            require(units.size <= 18)
            return (0 until (1 shl units.size)).map { mask ->
                units.indices.filter { i -> mask and (1 shl i) != 0 }.let { ids -> ids.sumOf { units[it] } to ids.size }
            }
        }
    }

    private companion object {
        fun grams(kg: Double) = (kg * 1000).roundToInt()
        fun bucket(grams: Int): Double = ((grams + 249) / 500) / 2.0
    }
}
