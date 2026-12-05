package train.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Пара — одинаковые грифы и блины, а не только одинаковый округлённый вес. */
class GearPairTest {
    @Test
    fun roundedWeightCannotHideDifferentPlates() {
        assertNotNull(GEAR.assemble(listOf(12.0), listOf(1)))
        // 11,85 и 12,05 округляются до 12, но одинаковой пары на металлических грифах нет.
        assertNull(GEAR.assemble(listOf(12.0, 12.0), listOf(1, 1)))
        assertNull(GEAR.setup(listOf(12.0, 12.0), 6.0, listOf(1, 1)))
        val pair = assertNotNull(GEAR.assemble(listOf(11.5, 11.5), listOf(1, 1)))
        assertEquals(1, pair.map { it.second }.distinct().size)
        assertEquals(11.45, GEAR.weight(pair.first().second))
    }

    @Test
    fun roundedWeightCannotHideDifferentHandles() {
        val gear = Gear(
            listOf(Handle("первый", 1.0, 100.0, 1), Handle("второй", 1.1, 100.0, 1)),
            listOf(Plate("1", 1.0, 10.0, 4)),
        )
        assertNotNull(gear.assemble(listOf(3.0)))
        assertNull(gear.assemble(listOf(3.0, 3.0)))
        val need = DumbbellNeed(null, "пара", listOf(3.0, 3.0))
        val plan = gear.schedule(listOf(need))
        assertEquals(listOf(need), plan.missing)
        assertTrue(gear.moments(listOf(need), plan).single().uses.isEmpty())
    }

    @Test
    fun everyBuilderPairHasIdenticalBuilds() {
        GEAR.present.forEach { handle ->
            GEAR.weights(handle).forEach weight@{ (weight, _) ->
                val pair = GEAR.setup(listOf(weight, weight), 6.0, listOf(handle, handle)) ?: return@weight
                assertEquals(1, pair.dumbbells.map { it.second }.distinct().size, "$handle: $weight")
            }
        }
    }

    @Test
    fun scheduleRebuildsSingleBeforeUsingItInPair() {
        val needs = listOf(
            DumbbellNeed(null, "одна", listOf(12.0)),
            DumbbellNeed(null, "пара", listOf(12.0, 12.0)),
            DumbbellNeed(null, "другая пара", listOf(9.0, 9.0)),
            DumbbellNeed(null, "снова пара", listOf(12.0, 12.0)),
        )
        val plan = GEAR.schedule(needs)
        assertTrue(plan.missing.isEmpty(), plan.toString())
        GEAR.moments(needs, plan).forEach { moment ->
            val builds = moment.uses.map { assertNotNull(moment.rig[it]) }
            assertEquals(moment.need.weights.size, builds.size)
            if (builds.size == 2) assertEquals(builds[0], builds[1], moment.need.at)
        }
    }

    @Test
    fun scheduleKeepsIdenticalMetalPairForLightDay() {
        val pass = listOf(
            DumbbellNeed(null, "молот", listOf(11.5, 11.5)),
            DumbbellNeed(null, "гоблет", listOf(11.5)),
            DumbbellNeed(null, "боковая", listOf(11.5)),
        )
        val plan = GEAR.schedule(pass + pass)
        assertTrue(plan.missing.isEmpty())
        assertEquals(0, plan.quickChanges + plan.slowChanges)
        val pair = plan.steps.single().changes.map { assertNotNull(it.to) }
        assertEquals(2, pair.size)
        assertEquals(pair[0], pair[1])
        assertEquals(1, pair[0].handle)
        assertEquals(11.45, GEAR.weight(pair[0]))
    }

    @Test
    fun allAvailablePairsStayIdenticalAcrossRebuilds() {
        val weights = GEAR.present.flatMap { handle -> GEAR.weights(handle).map { it.first } }.distinct().sorted()
            .filter { GEAR.assemble(listOf(it, it)) != null }
        val needs = (weights + weights.reversed()).map { DumbbellNeed(null, "$it", listOf(it, it)) }
        val plan = GEAR.schedule(needs)
        assertTrue(plan.missing.isEmpty(), plan.toString())
        GEAR.moments(needs, plan).forEach { moment ->
            val pair = moment.uses.map { assertNotNull(moment.rig[it]) }
            assertEquals(2, pair.size, moment.need.at)
            assertEquals(pair[0], pair[1], moment.need.at)
            GEAR.plates.indices.forEach { i ->
                assertTrue(moment.rig.filterNotNull().sumOf { 2 * it.side[i] } <= GEAR.plates[i].count)
            }
        }
    }

    @Test
    fun oldMixedRigDoesNotBecomePairByRounding() {
        val a = Dumbbell(1, listOf(0, 2, 0, 0, 1))
        val b = Dumbbell(1, listOf(1, 0, 2, 0, 0))
        val need = DumbbellNeed(null, "пара", listOf(12.0, 12.0))
        val old = GearPlan(listOf(GearStep(null, listOf(Rebuild(2, null, a), Rebuild(3, null, b)))), 0, 0, 0, emptyList())
        assertTrue(GEAR.moments(listOf(need), old).single().uses.isEmpty())
    }
}
