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

    // Набор с блинами по 5: 29 кг собирается только на металлическом грифе
    private val heavy = GEAR.copy(
        plates = listOf(
            Plate("5", 5.0, 32.0, 4, "металл"),
            Plate("2,5", 2.5, 25.0, 4, "металл"),
            Plate("2", 1.95, 36.0, 4, "пластик"),
            Plate("1,25", 1.25, 20.0, 4, "металл"),
        ),
    )
    private val bridgeNeeds = listOf(
        DumbbellNeed(null, "присед", listOf(18.0, 18.0)),
        DumbbellNeed(null, "мост", load = 29.0),
    )

    @Test
    fun heavyLoadIsBuiltAsDumbbellNotLoosePlates() {
        val plan = heavy.schedule(bridgeNeeds)
        assertTrue(plan.missing.isEmpty())
        val moment = heavy.moments(bridgeNeeds, plan).last()
        assertNull(moment.pack)
        assertEquals(29.0, roundWeight(heavy.weight(moment.rig[assertNotNull(moment.loadSlot)]!!)))
        val changes = assertNotNull(moment.step).changes
        assertEquals(18.0, roundWeight(heavy.weight(changes.first().from!!)), "надеваем на то, что уже на грифе")
        assertEquals(29.0, roundWeight(heavy.weight(assertNotNull(changes.first().to))))
        assertEquals(changes.size, changes.map { it.slot }.distinct().size)
    }

    @Test
    fun heavyLoadAloneIsBuiltInStart() {
        val needs = listOf(DumbbellNeed(null, "мост", load = 29.0))
        val plan = heavy.schedule(needs)
        assertEquals(1, plan.steps.size)
        assertNotNull(heavy.moments(needs, plan).single().loadSlot)
    }

    @Test
    fun heavyLoadFallsBackToLooseWhenNoDumbbellFits() {
        val gear = Gear(listOf(Handle("гриф", 1.0, 20.0, 1)), listOf(Plate("1", 1.0, 10.0, 2)), listOf(Loose("груз", 6.0, 2)))
        val needs = listOf(DumbbellNeed(null, "мост", load = 12.0))
        val moment = gear.moments(needs, gear.schedule(needs)).single()
        assertNull(moment.loadSlot)
        assertEquals(12.0, gear.weight(assertNotNull(moment.pack)))
    }

    @Test
    fun refitSaysWhatToAddAndWhereToTakePlates() {
        val moments = heavy.moments(bridgeNeeds, heavy.schedule(bridgeNeeds))
        val to = moments.last().rig[moments.last().loadSlot!!]!!
        val r = heavy.refit(moments.first().rig, null, listOf(to))
        val from = assertNotNull(r.refits.single().from)
        assertEquals(18.0, roundWeight(heavy.weight(from)))
        assertEquals(to.handle, from.handle)
        // Блинов по 5 всего четыре: два уже на грифе, два — с другой гантели
        val five = r.sources.single()
        assertEquals(18.0, roundWeight(heavy.weight(assertNotNull(five.donor))))
        assertEquals(listOf(2, 0, 0, 0), five.plates)
    }

    @Test
    fun refitTakesPlatesFromPackFirst() {
        val pack = Pack(listOf(0, 4, 0, 0), listOf(0, 0), listOf(0, 0))
        val to = Dumbbell(1, listOf(0, 1, 0, 0))
        val r = heavy.refit(List(4) { null }, pack, listOf(to))
        assertNull(r.refits.single().from)
        assertEquals(listOf(PlateSource(null, listOf(0, 2, 0, 0))), r.sources)
        assertTrue(heavy.refit(List(4) { null }, null, listOf(to)).sources.isEmpty())
    }
}
