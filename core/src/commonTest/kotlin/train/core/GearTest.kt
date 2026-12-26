package train.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Набор на 05.12.2026: два пластиковых грифа, два металлических, пластиковые блины с недовесом.
 * На пластиковом по линейке 150 мм, на деле влезает 2,5+2+1,5+1,25+1,25 металл = 154.
 */
val GEAR = Gear(
    handles = listOf(
        Handle("пластиковый гантельный гриф", 0.35, 154.0, 2, quick = false, lengthMm = 465.0),
        Handle("металлический гантельный гриф", 1.55, 112.0, 2, quick = true, lengthMm = 390.0),
    ),
    plates = listOf(
        Plate("2,5", 2.35, 37.0, 4, "пластик"),
        Plate("2", 1.95, 36.0, 4, "пластик"),
        Plate("1,5", 1.45, 33.0, 4, "пластик"),
        Plate("1,25", 1.15, 28.0, 4, "пластик"),
        Plate("1,25", 1.25, 20.0, 4, "металл"),
    ),
    loose = listOf(Loose("бутылка 1,5 л", 1.5, 2), Loose("бутылка 1 л", 1.0, 2)),
)

private const val PLASTIC = 0
private const val METAL = 1

class GearTest {
    @Test
    fun roundsToHalfMiddleDown() {
        assertEquals(14.0, roundWeight(14.15))
        assertEquals(14.0, roundWeight(14.25), "середина — вниз")
        assertEquals(14.5, roundWeight(14.26))
        assertEquals(4.0, roundWeight(4.25))
        assertEquals(9.0, roundWeight(8.95))
        assertEquals(17.0, roundWeight(16.85))
        assertEquals(23.5, roundWeight(23.7))
        assertEquals(12.0, roundWeight(12.0))
    }

    @Test
    fun formatsKg() {
        assertEquals("13,85", kg(13.85))
        assertEquals("12", kg(12.0))
        assertEquals("12,5", kg(12.5))
    }

    @Test
    fun buildsRespectSleeveAndStock() {
        val plastic = GEAR.builds(PLASTIC)
        assertEquals(18.65, GEAR.weight(plastic.last()), "2,5+2,5+2+1,25м+1,25м = 150 мм")
        assertEquals(14.85, GEAR.weight(GEAR.builds(METAL).last()), "2,5+2,5+2 = 110 мм из 112")
        assertEquals(0.35, GEAR.weight(plastic.first()), "пустой гриф — тоже вес")
        // Блинов на сторону не больше половины запаса
        assertTrue(plastic.all { d -> d.side.withIndex().all { (i, k) -> 2 * k <= GEAR.plates[i].count } })
    }

    @Test
    fun oldFifteenIsFourteen() {
        val old = Dumbbell(PLASTIC, listOf(1, 1, 1, 1, 0))
        assertEquals(14.15, GEAR.weight(old))
        assertEquals("пластиковый гантельный гриф 14,15 (~14): 2,5+2+1,5+1,25 пластик на сторону", GEAR.describe(old))
    }

    @Test
    fun weightsListPicksClosestBuild() {
        val w = GEAR.weights(METAL).toMap()
        val twelve = assertNotNull(w[12.0])
        assertTrue(kotlin.math.abs(GEAR.weight(twelve) - 12.0) <= 0.25)
        assertNull(GEAR.weights(METAL).firstOrNull { it.first > 15.0 }, "на металлическом больше 14,85 не собрать")
        assertEquals(0.5 to 1.5, GEAR.nearest(1.0), "1 кг не собрать: пустой пластиковый и пустой металлический")
    }

    @Test
    fun twoHeavyDumbbellsOnPlastic() {
        // Румынская 03.12, «17»: 2,5+2+1,5+1,25 пластик+1,25 металл на сторону = 16,65, только на пластиковых
        val got = assertNotNull(GEAR.assemble(listOf(16.5, 16.5)))
        assertEquals(listOf(16.65, 16.65), got.map { GEAR.weight(it.second) })
        assertTrue(got.all { it.second.handle == PLASTIC })
        assertNull(GEAR.assemble(listOf(17.0, 17.0)))
    }

    @Test
    fun packTakesSinglePlatesHandlesAndBottles() {
        // Подтягивания 03.12, «+7,5»: четыре пластиковых 1,25 и два металлических = 7,1
        val only125 = listOf(0, 0, 0, 4, 2)
        val p = assertNotNull(GEAR.pack(7.0, only125, listOf(0, 0), listOf(0, 0)))
        assertEquals(7.1, GEAR.weight(p))
        assertEquals("2× блин 1,25, металл (по 1,25 кг); 4× блин 1,25, пластик (по 1,15 кг) — 7,1 (~7) кг", GEAR.packText(p))
        // Блинов нет: два металлических грифа и бутылки
        val q = assertNotNull(GEAR.pack(6.0, List(5) { 0 }, listOf(0, 2)))
        assertEquals(6.0, roundWeight(GEAR.weight(q)))
        assertEquals(listOf(0, 2), q.handles)
        assertNull(GEAR.pack(20.0, List(5) { 0 }, listOf(0, 0)))
        // Каждая штука — один раз: из двух бутылок по 1,5 и двух по 1 больше 5 не набрать
        assertNull(GEAR.pack(6.0, List(5) { 0 }, listOf(0, 0)))
        assertEquals("2× бутылка 1,5 л, 2× бутылка 1 л — 5 кг", GEAR.packText(assertNotNull(GEAR.pack(5.0, List(5) { 0 }, listOf(0, 0)))))
    }

    @Test
    fun loadsListsExactlyWhatPacks() {
        val halves = (1..80).map { it * 0.5 }
        assertEquals(halves.filter { GEAR.pack(it) != null }, GEAR.loads().filter { it <= 40 })
        // Рядом с парой 16,5 — только из того, что осталось, той же сборкой, что покажет setup
        val pair = listOf(16.5, 16.5)
        assertEquals(halves.filter { GEAR.setup(pair, it, listOf(PLASTIC, PLASTIC))?.pack != null }, GEAR.loads(PLASTIC, 16.5, 2))
        assertEquals(emptyList(), Gear().loads())
    }

    @Test
    fun scheduleLoadsBackpackFromWhatIsFree() {
        val pass = listOf(
            DumbbellNeed(null, "румынская", listOf(16.5, 16.5)),
            DumbbellNeed(null, "подтягивания", load = 6.0),
        )
        val plan = GEAR.schedule(pass + pass)
        assertTrue(plan.missing.isEmpty(), plan.toString())
        assertEquals(0, plan.quickChanges + plan.slowChanges + plan.packChanges, plan.steps.toString())
        val start = GEAR.equipmentSteps(plan).single()
        assertTrue("груз:" in start.setup && "металлический гантельный гриф" in start.setup, start.setup)
    }

    @Test
    fun unpairedHeavyAndLight() {
        // Не парные: одна тяжёлая — все тяжёлые блины на один гриф, вторая лёгкая
        val got = assertNotNull(GEAR.assemble(listOf(18.5, 4.0)))
        assertEquals(listOf(18.5, 4.0), got.map { roundWeight(GEAR.weight(it.second)) })
        assertNull(GEAR.assemble(listOf(18.5, 18.5)), "двух по 18,5 из набора не собрать")
    }

    @Test
    fun assembleNeverOverusesPlates() {
        val got = assertNotNull(GEAR.assemble(listOf(12.0, 12.0, 9.0, 4.0)))
        val used = GEAR.plates.indices.map { i -> got.sumOf { 2 * it.second.side[i] } }
        assertTrue(used.zip(GEAR.stock).all { (u, s) -> u <= s }, "$used")
        assertEquals(4, got.map { it.first }.distinct().size, "каждой гантели — свой гриф")
    }

    @Test
    fun scheduleKeepsWhatIsBuilt() {
        // Круг: молот двумя по 9, гоблет 12, ×3 прохода — всё собирается в начале, перестановок нет
        val pass = listOf(DumbbellNeed(null, "молот", listOf(9.0, 9.0)), DumbbellNeed(null, "гоблет", listOf(12.0)))
        val plan = GEAR.schedule(pass + pass + pass)
        assertEquals(1, plan.steps.size, plan.steps.toString())
        assertEquals(3, plan.steps[0].changes.size)
        assertEquals(0, plan.quickChanges + plan.slowChanges)
        assertTrue(plan.missing.isEmpty())
    }

    @Test
    fun scheduleChangesQuickHandleFirst() {
        val needs = listOf(
            DumbbellNeed(null, "румынская", listOf(14.0, 14.0)),
            DumbbellNeed(null, "махи", listOf(4.0, 4.0)),
            DumbbellNeed(null, "румынская", listOf(14.0, 14.0)),
            DumbbellNeed(null, "молот", listOf(12.0, 12.0)),
        )
        val plan = GEAR.schedule(needs)
        // Две по 14 на пластиковых и махи 4 на металлических — всё в начале. Под молот 12 свободных
        // блинов нет: снимаем по 1,25 с пластиковых, румынская дальше не нужна
        assertTrue(plan.missing.isEmpty())
        assertEquals(1, plan.steps.size - 1, plan.steps.toString())
        assertEquals(2, plan.slowChanges)
        val steps = GEAR.equipmentSteps(plan)
        assertEquals("Начало", steps.first().at)
        steps.forEach { println("${it.at}: ${it.setup}") }
    }

    @Test
    fun scheduleCountsRequiredSlowChangesForSymmetricPairs() {
        // Пара 14 забирает крупные пластиковые блины. Одинаковую пару 9 на свободных металлических
        // не собрать: переходы 14 → 9 → 14 → 9 требуют пересборки обоих пластиковых грифов.
        val pass = listOf(
            DumbbellNeed(null, "румынская", listOf(14.0, 14.0)),
            DumbbellNeed(null, "подтягивания", load = 6.0),
            DumbbellNeed(null, "молот", listOf(9.0, 9.0)),
        )
        val plan = GEAR.schedule(pass + pass)
        assertTrue(plan.missing.isEmpty())
        assertEquals(6, plan.slowChanges, plan.steps.toString())
        assertEquals(0, plan.packChanges)
        assertEquals(0, plan.quickChanges)
        GEAR.moments(pass + pass, plan).filter { it.need.weights.size == 2 }.forEach { moment ->
            val pair = moment.uses.map { moment.rig[it] }
            assertEquals(2, pair.size)
            assertEquals(pair[0], pair[1])
        }
    }

    @Test
    fun unbuildableNeedIsReported() {
        val plan = GEAR.schedule(listOf(DumbbellNeed(null, "тяжело", listOf(30.0))))
        assertEquals(1, plan.missing.size)
    }

    @Test
    fun needsFromPlanFollowPasses() {
        val a = newId()
        val b = newId()
        val body = PlanBody(
            blocks = listOf(
                Block(
                    title = "Круг I",
                    items = listOf(
                        BlockItem(exerciseId = a, sets = listOf(TargetSet(weight = 12.0), TargetSet(weight = 12.0))),
                        BlockItem(exerciseId = b, sets = listOf(TargetSet(weight = 14.15), TargetSet(repsMin = 10))),
                    ),
                ),
            ),
        )
        val needs = body.dumbbellNeeds({ if (it == a) 2 else 1 }, { if (it == a) "Молот" else "Гоблет" })
        assertEquals(listOf("Молот · 1-й проход", "Гоблет · 1-й проход", "Молот · 2-й проход"), needs.map { it.at })
        assertEquals(listOf(12.0, 12.0), needs[0].weights)
        assertEquals(listOf(14.0), needs[1].weights, "вес плана — до 0,5")
        assertEquals(listOf(0, 0, 1), needs.map { it.pass })
        assertEquals(body.blocks[0].items[0].id, needs[2].itemId)
    }

    @Test
    fun layoutNeedsSkipRemovedItems() {
        val a = newId()
        val b = newId()
        val layout = WorkoutLayout(
            listOf(
                LayoutBlock(
                    newId(), BlockRole.WARMUP, null,
                    listOf(LayoutItem(newId(), a, RecordType.WEIGHT_REPS, false, listOf(TargetSet(weight = 4.0)))),
                ),
                LayoutBlock(
                    newId(), BlockRole.MAIN, "Круг",
                    listOf(
                        LayoutItem(newId(), a, RecordType.WEIGHT_REPS, false, listOf(TargetSet(weight = 9.0))),
                        LayoutItem(newId(), b, RecordType.WEIGHT_REPS, false, listOf(TargetSet(weight = 14.0)), removed = true),
                    ),
                ),
            ),
        )
        val needs = layout.dumbbellNeeds({ 2 }, { null })
        assertEquals(listOf("Разминка", "Круг"), needs.map { it.at })
        assertEquals(listOf(0, 1), needs.map { it.block })
        assertEquals(layout.blocks[1].items[0].id, needs[1].itemId)
    }

    @Test
    fun momentsFollowChanges() {
        val pass = listOf(
            DumbbellNeed(null, "румынская", listOf(14.0, 14.0)),
            DumbbellNeed(null, "подтягивания", load = 6.0),
            DumbbellNeed(null, "молот", listOf(9.0, 9.0)),
        )
        val needs = pass + pass.map { it.copy(pass = 1) }
        val plan = GEAR.schedule(needs)
        val ms = GEAR.moments(needs, plan)
        assertEquals(needs.size, ms.size)
        ms.forEach { m ->
            // Каждый подход берёт гантели своего веса из того, что на грифах
            assertEquals(m.need.weights, m.uses.map { roundWeight(GEAR.weight(m.rig[it]!!)) })
            m.need.load?.let { assertEquals(it, roundWeight(GEAR.weight(m.pack!!))) }
        }
        // Перестановки — ровно шаги плана, у тех же подходов
        assertEquals(plan.steps.drop(1), ms.mapNotNull { it.step })
        assertNull(ms[0].step, "всё для первого подхода собрано в начале")
    }

    @Test
    fun gearTextAndRanges() {
        assertEquals("0,5, 2,5–4, 6", ranges(listOf(0.5, 2.5, 3.0, 3.5, 4.0, 6.0)))
        assertEquals("ничего", ranges(emptyList()))
        val text = GEAR.toText()
        println(text)
        assertTrue("пластиковый гантельный гриф ×2 — 0,35 кг, 154 мм на сторону, блины меняются долго" in text, text)
        assertTrue("1,25 металл ×4 — 1,25 кг, 20 мм" in text, text)
        assertTrue("бутылка 1,5 л ×2 — 1,5 кг" in text, text)
        assertTrue("собирается (до 0,5): пластиковый гантельный гриф 0,5, " in text, text)
    }

    @Test
    fun gearProblems() {
        assertTrue(GEAR.problems().isEmpty())
        val bad = GEAR.copy(plates = GEAR.plates + Plate(" ", 0.0, 20.0, -1))
        assertEquals(3, bad.problems().size, bad.problems().toString())
        val many = GEAR.copy(handles = GEAR.handles + Handle("ещё", 1.0, 100.0, 6))
        assertEquals(1, many.problems().size)
    }

    /** Гриф 1 кг и два блина по 1 кг: на нём 1 или 3, но не одновременно с грузом. */
    private val tiny = Gear(listOf(Handle("гриф", 1.0, 100.0, 1, quick = true)), listOf(Plate("1", 1.0, 10.0, 2)))

    @Test
    fun assembleFindsWhatLimitedSearchMissed() {
        // Перебор, обрезанный до шести вариантов на вес, этой четвёрки не находил
        val got = assertNotNull(GEAR.assemble(listOf(14.5, 11.5, 6.5, 3.0)))
        assertEquals(listOf(14.5, 11.5, 6.5, 3.0), got.map { roundWeight(GEAR.weight(it.second)) })
        val used = got.fold(List(GEAR.plates.size) { 0 }) { f, (_, d) -> f.mapIndexed { i, n -> n + 2 * d.side[i] } }
        assertTrue(used.indices.all { used[it] <= GEAR.stock[it] }, used.toString())
    }

    @Test
    fun scheduleKeepsRebuildWhenLoadFails() {
        // Гантель пересобрана, груз 9 не собрать: подход — в missing, а перестановка 1 → 3 записана
        val needs = listOf(
            DumbbellNeed(null, "раз", listOf(1.0)),
            DumbbellNeed(null, "два", listOf(3.0), load = 9.0),
            DumbbellNeed(null, "три", listOf(3.0)),
        )
        val plan = tiny.schedule(needs)
        assertEquals(listOf("два"), plan.missing.map { it.at })
        val built = plan.steps.flatMap { it.changes }.mapNotNull { it.to }.map { roundWeight(tiny.weight(it)) }
        assertEquals(listOf(1.0, 3.0), built, plan.steps.toString())
    }

    @Test
    fun setupLoadComesFromWhatDumbbellLeaves() {
        // Одна гантель 3 на единственном грифе забирает оба блина: груза 2 не остаётся
        val s = assertNotNull(tiny.setup(listOf(3.0), 2.0, slots = listOf(0)))
        assertEquals(3.0, tiny.weight(s.dumbbells.single().second))
        assertNull(s.pack)
    }

    @Test
    fun handleOutOfStockBuildsNothing() {
        val g = GEAR.copy(handles = listOf(GEAR.handles[PLASTIC].copy(count = 0), GEAR.handles[METAL]))
        assertEquals(listOf(METAL), g.present)
        assertEquals(null to 1.5, g.nearest(0.5), "пустой пластиковый 0,35 (~0,5) не в счёт")
        assertTrue("пластиковый гантельный гриф 0,5" !in g.toText(), g.toText())
    }

    @Test
    fun pairOfSameWeightIsTwins() {
        // 2+1,5+1,5 (10,05) ближе к 10, но полуторок на две не хватит; 2,5+1,25+1,25 (9,85) — на обе
        val got = assertNotNull(GEAR.assemble(listOf(10.0, 10.0), listOf(PLASTIC, PLASTIC)))
        assertEquals(1, got.map { it.second }.distinct().size, got.toString())
        assertEquals(9.85, GEAR.weight(got[0].second))
    }

    /** Точная 3 — по 1 на сторону — забирает килограммовые блины; 2,8 (~3) на 0,9 оставляет их грузу 2,5. */
    private val spare = Gear(
        listOf(Handle("гриф", 1.0, 100.0, 1)),
        listOf(Plate("1", 1.0, 10.0, 2), Plate("0,9", 0.9, 10.0, 2)),
        listOf(Loose("гирька", 0.3, 1)),
    )

    @Test
    fun setupPicksDumbbellThatLeavesLoad() {
        val s = assertNotNull(spare.setup(listOf(3.0), 2.5))
        assertEquals(2.8, spare.weight(s.dumbbells.single().second))
        assertEquals("2× блин 1, материал не указан (по 1 кг), гирька — 2,3 (~2,5) кг", spare.packText(assertNotNull(s.pack)))
    }

    @Test
    fun scheduleBuildsDumbbellThatLeavesLoad() {
        // Тот же подход в плане: в «Начале» сразу 2,8 и груз, а не точная 3 и груз в missing
        val plan = spare.schedule(listOf(DumbbellNeed(null, "подход", listOf(3.0), load = 2.5)))
        assertEquals(emptyList(), plan.missing)
        val start = plan.steps.single()
        assertEquals(listOf(2.8), start.changes.map { spare.weight(it.to!!) })
        assertEquals("2× блин 1, материал не указан (по 1 кг), гирька — 2,3 (~2,5) кг", spare.packText(assertNotNull(start.pack)))
    }

    @Test
    fun scheduleRebuildsUsedDumbbellForLoad() {
        // Точной 3 уже работали — переход на 2,8 ради груза это перестановка, а не «Начало»
        val plan = spare.schedule(
            listOf(DumbbellNeed(null, "раз", listOf(3.0)), DumbbellNeed(null, "два", listOf(3.0), load = 2.5)),
        )
        assertEquals(emptyList(), plan.missing)
        assertEquals(listOf(3.0), plan.steps[0].changes.map { spare.weight(it.to!!) })
        val step = plan.steps[1]
        assertEquals("два", step.need?.at)
        assertEquals(listOf(2.8), step.changes.map { spare.weight(it.to!!) })
        assertTrue(step.repack)
    }
}
