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

    /** Два быстрых грифа по 1 кг; 11 — это «5», «2,5+2,5» или «2,5+1,25+1,25». */
    private val stack = Gear(
        listOf(Handle("гриф", 1.0, 100.0, 2, quick = true)),
        listOf(Plate("5", 5.0, 20.0, 4), Plate("2,5", 2.5, 20.0, 4), Plate("1,25", 1.25, 20.0, 4)),
    )

    private fun d(vararg side: Int) = Dumbbell(0, side.toList())

    @Test
    fun movesCountOuterPlatesOverChangedRoot() {
        assertEquals(1, stack.moves(d(1, 1, 0), d(1, 1, 1)), "добавить крайний")
        assertEquals(2, stack.moves(d(1, 1, 0), d(1, 0, 1)), "сменить крайний")
        assertEquals(4, stack.moves(d(1, 0, 1), d(0, 1, 1)), "сменить корневой: 1,25 тоже снять и вернуть")
        assertEquals(3, stack.moves(d(1, 0, 1), d(2, 0, 1)), "вторая «5» встаёт под 1,25")
        assertEquals(2, stack.moves(null, d(1, 0, 1)))
        assertEquals(2, stack.moves(d(1, 0, 1), null))
        assertEquals(0, stack.moves(d(1, 1, 1), d(1, 1, 1)))
    }

    @Test
    fun scheduleAddsOuterPlateInsteadOfRebuildingRoot() {
        // 18,5 = 5+2,5+1,25: на 16 (5+2,5) надеть один блин, на 13,5 (5+1,25) — снять 1,25 и надеть два
        for (first in listOf(listOf(16.0, 13.5), listOf(13.5, 16.0))) {
            val needs = (first + 18.5).map { DumbbellNeed(null, "$it", listOf(it)) }
            val plan = stack.schedule(needs)
            val change = plan.steps.drop(1).single().changes.single()
            assertEquals(16.0, stack.weight(assertNotNull(change.from)))
            assertEquals(2, plan.plateMoves, "по блину с каждой стороны")
        }
    }

    /** Один гриф, веса по очереди. */
    private fun oneBar(vararg ws: Double): GearPlan {
        val one = stack.copy(handles = stack.handles.map { it.copy(count = 1) })
        return one.schedule(ws.map { DumbbellNeed(null, "$it", listOf(it)) })
    }

    @Test
    fun plateThatStaysSitsAtTheHandle() {
        // 16 = 5+2,5 → 6 = 2,5: «5» уходит, поэтому она снаружи — снять один блин, а не всё
        val plan = oneBar(16.0, 6.0)
        val (start, change) = plan.steps.map { it.changes.single() }
        assertEquals(listOf(1, 0), stack.stack(assertNotNull(start.to)))
        assertEquals(listOf(1), stack.stack(assertNotNull(change.to)))
        assertEquals(2, plan.plateMoves, "по блину с каждой стороны")
        assertEquals("гриф 16: 2,5+5 на сторону, от рукояти", stack.describe(start.to))
        assertEquals("снять 5 на сторону", stack.diffText(change.from, change.to))
    }

    @Test
    fun heavyPlatesStayAtTheHandleWithoutReason() {
        val d = oneBar(18.5, 18.5).steps.single().changes.single().to
        assertEquals(d(1, 1, 1), d, "ничего не снимать — обычный порядок")
        assertEquals(listOf(0, 1, 2), stack.stack(d!!))
    }

    @Test
    fun refitPutsNewPlatesOverThoseThatStay() {
        // На грифе 1,25; для 13,5 (5+1,25) «5» садится сверху — снимать нечего
        val refit = stack.refit(listOf(d(0, 0, 1), null), null, listOf(d(1, 0, 1))).refits.single()
        assertEquals(listOf(2, 0), stack.stack(refit.to))
        assertEquals(1, stack.moves(refit.from, refit.to))
        // Порядок из плана — как есть
        val planned = Dumbbell(0, listOf(1, 1, 0), listOf(1, 0))
        assertEquals(planned, stack.refit(listOf(null, null), null, listOf(planned)).refits.single().to)
    }

    @Test
    fun startKeepsRootForNextWeight() {
        // 8,5 = 2,5+1,25: с «2,5+1,25+1,25» снимается крайний, с «5» пришлось бы разобрать всё
        val one = stack.copy(handles = stack.handles.map { it.copy(count = 1) })
        val plan = one.schedule(listOf(DumbbellNeed(null, "11", listOf(11.0)), DumbbellNeed(null, "8,5", listOf(8.5))))
        assertEquals(listOf(d(0, 1, 2)), plan.steps.first().changes.map { it.to })
        assertEquals(2, plan.plateMoves)
    }

    @Test
    fun setupPrefersBuildCloseToRig() {
        val now = listOf(d(0, 1, 1), d(2, 2, 0))
        assertEquals(d(1, 0, 0), assertNotNull(stack.setup(listOf(11.0), null)).dumbbells.single().second)
        assertEquals(d(0, 1, 2), assertNotNull(stack.setup(listOf(11.0), null, rig = now)).dumbbells.single().second)
    }

    @Test
    fun hintsTellToTakeOffAndReturnOuterPlate() {
        // Один гриф, по одному блину 2,5 и 5 на сторону: из-под «5» достают 2,5
        val tiny = stack.copy(
            handles = stack.handles.map { it.copy(count = 1) },
            plates = listOf(stack.plates[0].copy(count = 2), stack.plates[1].copy(count = 2)),
        )
        val plan = tiny.schedule(listOf(6.0, 16.0, 11.0).map { DumbbellNeed(null, "$it", listOf(it)) })
        val (from, to) = plan.steps.last().changes.single()
            .let { assertNotNull(it.from) to assertNotNull(it.to) }
        assertEquals(listOf(1, 0), tiny.stack(from))
        assertEquals(listOf(1, 0), tiny.beyond(from, to))
        assertEquals(listOf(0), tiny.beyond(to, from))
        assertEquals("снять 2,5+5, надеть 5 на сторону", tiny.diffText(from, to))
        assertEquals(8, plan.plateMoves, "надеть 5; снять 5 и 2,5, вернуть 5 — с двух сторон")
    }

    @Test
    fun setupPricesPairOnTwoBars() {
        val many = stack.copy(plates = stack.plates.map { it.copy(count = 8) })
        // Готова «2,5+2,5», но на втором грифе 2,5 зажат снаружи: до такой же — 5 блинов.
        // Пара «2,5+1,25+1,25» дешевле: вторая уже такая, на первой 3 блина
        val now = listOf(d(0, 2, 0), Dumbbell(0, listOf(0, 1, 2), listOf(2, 2, 1)))
        val got = assertNotNull(many.setup(listOf(11.0, 11.0), null, listOf(0, 0), now)).dumbbells.map { it.second }
        assertEquals(List(2) { d(0, 1, 2) }, got)
        assertEquals(3, many.refit(now, null, got).refits.sumOf { many.moves(it.from, it.to) })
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
