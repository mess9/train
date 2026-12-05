package train.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Регрессии сборок: изменения тренировки и комплект из гантелей с утяжелителем. */
class GearWorkoutTest {
    private val tiny = Gear(
        listOf(Handle("гриф", 1.0, 100.0, 1, quick = true)),
        listOf(Plate("1", 1.0, 10.0, 2, "металл")),
        listOf(Loose("груз 6 кг", 6.0, 1)),
    )

    @Test
    fun deletedSetIsNeitherNextNorNeeded() {
        val ex = exercise("Жим")
        val a = item(ex, TargetSet(weight = 1.0))
        val b = item(ex, TargetSet(weight = 3.0))
        val w = workout(block(a, b))
        val session = Session(newId(), workout = w, sets = listOf(w.fact(a, 1, deleted = true)))
        // Даже прежний расчёт, в котором ещё есть удалённая строка, не выбирает её следующей.
        val oldNeeds = w.layout.dumbbellNeeds({ 1 }, { null })
        val moments = tiny.moments(oldNeeds, tiny.schedule(oldNeeds))
        assertEquals(1, moments.nextUnfinished(session.passes()))
        assertEquals(listOf(b.id), session.dumbbellNeeds({ 1 }, { null }).map { it.itemId })
    }

    @Test
    fun needsUseEditedAndAdditionalSetsAndPrefill() {
        val ex = exercise("Жим")
        val a = item(ex, TargetSet(weight = 1.0), TargetSet())
        val b = block(a)
        val w = workout(b)
        val previous = w.fact(a, 2, weight = 9.0)
        val session = Session(newId(), workout = w, previous = listOf(previous))
            .edit(b.id, a.id, 1, SetValues(weight = 3.0))
            .addSet(b.id, a.id)
        val needs = session.dumbbellNeeds({ 2 }, { null })
        assertEquals(listOf(0, 1, 2), needs.map { it.pass })
        assertEquals(listOf(listOf(3.0, 3.0), listOf(9.0, 9.0), listOf(9.0, 9.0)), needs.map { it.weights })
    }

    @Test
    fun usedAsLoadCannotBeChangedInStart() {
        val needs = listOf(
            DumbbellNeed(null, "груз 3", load = 3.0),
            DumbbellNeed(null, "груз 9", load = 9.0),
            DumbbellNeed(null, "гантель 3", listOf(3.0)),
        )
        val plan = tiny.schedule(needs)
        assertTrue(plan.missing.isEmpty())
        val moments = tiny.moments(needs, plan)
        assertEquals(3.0, tiny.weight(assertNotNull(moments[0].rig.single())))
        assertNull(moments[0].pack)
        assertNotNull(moments[1].step)
        assertEquals(9.0, tiny.weight(assertNotNull(moments[1].pack)))
    }

    @Test
    fun presetLoadUsesStockRemainingAfterExactDumbbells() {
        val need = DumbbellNeed(null, "пара и груз", listOf(6.0, 6.0), load = 5.0)
        val moment = GEAR.moments(listOf(need), GEAR.schedule(listOf(need))).single()
        val exact = moment.uses.map { moment.rig[it]!! }
        val pack = assertNotNull(GEAR.packRemaining(5.0, exact))
        GEAR.plates.indices.forEach { i ->
            assertTrue(exact.sumOf { 2 * it.side[i] } + pack.plates[i] <= GEAR.plates[i].count)
        }
        assertEquals(5.0, roundWeight(GEAR.weight(pack)))
    }

    @Test
    fun loadOnlyKeepsAllInventoryAvailable() {
        val setup = assertNotNull(tiny.setup(emptyList(), 9.0, slots = emptyList()))
        assertTrue(setup.dumbbells.isEmpty())
        assertEquals(9.0, tiny.weight(assertNotNull(setup.pack)))
        assertEquals(setup.pack, tiny.packRemaining(9.0, emptyList()))
    }

    @Test
    fun packNamesMaterialEvenWhenLabelIsUnique() {
        val pack = Pack(listOf(1, 1, 0, 0, 0), listOf(0, 0), listOf(0, 0))
        assertEquals(
            "1× блин 2,5, пластик (по 2,35 кг); 1× блин 2, пластик (по 1,95 кг) — 4,3 (~4,5) кг",
            GEAR.packText(pack),
        )
    }
}
