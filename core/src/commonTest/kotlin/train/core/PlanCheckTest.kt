package train.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PlanCheckTest {
    private fun ex(name: String, implements: Int = 1) = Exercise(newId(), name, implements = implements)

    private val jump = ex("скакалка")
    private val squat = ex("гоблет")
    private val press = ex("жим", implements = 2)
    private val row = ex("тяга")
    private val plank = ex("планка")
    private val knees = ex("подъём коленей")
    private val stretch = ex("растяжка")
    private val all = listOf(jump, squat, press, row, plank, knees, stretch).associateBy { it.id }

    /** Быстрые грифы по 2 кг и четыре блина по 2: пара собирается до 6 кг, одна гантель — до 10. */
    private val gear = Gear(listOf(Handle("гриф", 2.0, 100.0, 3, quick = true)), listOf(Plate("2", 2.0, 20.0, 4)))
    private val baskets = listOf(
        Basket("ноги", listOf(squat.id)), Basket("жим", listOf(press.id)), Basket("тяга", listOf(row.id)),
        Basket("кор", listOf(plank.id)), Basket("связка", listOf(knees.id), even = false),
    )
    private val profile = Profile(gear = gear, baskets = baskets)

    private fun item(e: Exercise, vararg weights: Double?) =
        BlockItem(exerciseId = e.id, sets = weights.map { TargetSet(weight = it, repsMin = 8, repsMax = 10) })

    private fun plan(
        main: List<BlockItem> = listOf(item(squat, 10.0), item(press, 6.0), item(knees, null), item(row, 2.0), item(plank, null)),
        equipment: List<EquipmentStep> = listOf(EquipmentStep(setup = "гантели")),
    ) = PlanBody(
        listOf(
            Block(role = BlockRole.WARMUP, items = listOf(item(jump, null))),
            Block(role = BlockRole.MAIN, title = "Круг I", items = main),
            Block(role = BlockRole.COOLDOWN, items = listOf(item(stretch, null))),
        ),
        equipment = equipment,
    )

    private fun check(body: PlanBody, p: Profile = profile) = checkPlan(body, all, p)

    @Test
    fun goodPlanHasNoIssues() {
        assertEquals(emptyList(), check(plan()))
    }

    @Test
    fun blocksMustBeAllThreeInOrder() {
        val body = plan()
        val issues = check(body.copy(blocks = listOf(body.blocks[1], body.blocks[0])))
        assertTrue(issues.all { it.error })
        assertTrue(issues.any { "нет блока COOLDOWN" in it.text }, issues.issuesText())
        assertTrue(issues.any { "MAIN → WARMUP" in it.text }, issues.issuesText())
    }

    @Test
    fun weightOnlyByHalfKilo() {
        val issues = check(plan(main = listOf(item(squat, 6.25), item(press, 6.0), item(row, 2.0), item(plank, null))))
        assertEquals(listOf("Круг I · гоблет, подход 1: вес 6,25 — только с шагом 0,5 кг"), issues.filter { it.error }.map { it.text })
    }

    @Test
    fun pairThatDoesNotAssembleIsError() {
        // Одна гантель 10 собирается, пара 10 — нет: блинов на две не хватит
        val issues = check(plan(main = listOf(item(squat, 2.0), item(press, 10.0), item(row, 2.0), item(plank, null))))
        val e = issues.single { it.error }
        assertTrue("не собрать" in e.text && "жим" in e.text && "10 + 10" in e.text, e.text)
    }

    @Test
    fun missingEquipmentStepsIsWarning() {
        val issues = check(plan(equipment = emptyList()))
        assertTrue(issues.single().let { !it.error && "dumbbell plan" in it.text })
        // Без набора гантелей в профиле про сборки не говорим
        assertEquals(emptyList(), check(plan(equipment = emptyList()), profile.copy(gear = null)))
    }

    @Test
    fun unevenBasketsAndLooseExercisesAreWarnings() {
        val issues = check(plan(main = listOf(item(squat, 10.0), item(squat, 10.0), item(press, 6.0), item(row, 2.0), item(plank, null), item(jump, null))))
        assertTrue(issues.none { it.error }, issues.issuesText())
        assertTrue(issues.any { it.text.startsWith("корзины неровные: ноги 2 · жим 1 · тяга 1 · кор 1 · связка 0") }, issues.issuesText())
        assertTrue(issues.any { it.text == "без корзины в основных блоках: скакалка — впиши в profile.baskets" }, issues.issuesText())
        // Связка не в счёт: два подъёма коленей корзины не ломают
        assertEquals(emptyList(), check(plan(main = plan().blocks[1].items + item(knees, null))))
    }

    @Test
    fun coachRulesReplaceDefaults() {
        val body = plan()
        val mainOnly = body.copy(blocks = listOf(body.blocks[1]))
        assertEquals(emptyList(), check(mainOnly, profile.copy(coach = Coach(warmup = false, cooldown = false))))
        assertEquals(
            listOf("нет блока COOLDOWN: в каждом плане MAIN, COOLDOWN"),
            check(mainOnly, profile.copy(coach = Coach(warmup = false))).map { it.text },
        )
        // Основной блок нужен всегда
        val none = check(body.copy(blocks = listOf(body.blocks[0])), profile.copy(coach = Coach(cooldown = false)))
        assertTrue(none.any { it.error && "нет блока MAIN" in it.text }, none.issuesText())

        // Шаг 2,5: 10 годится, 6 и 2 — нет
        val step = check(body, profile.copy(coach = Coach(weightStep = 2.5))).filter { it.error }.map { it.text }
        assertEquals(
            listOf("жим, подход 1: вес 6", "тяга, подход 1: вес 2").map { "Круг I · $it — только с шагом 2,5 кг" }, step,
        )
    }

    @Test
    fun slowChangesLimitIsFromCoach() {
        val slow = Gear(listOf(Handle("гриф", 2.0, 100.0, 1, quick = false)), listOf(Plate("2", 2.0, 20.0, 4)))
        // Одна гантель, вес меняется на каждом подходе: 6 → 10 → 6 → 10
        val body = plan(main = listOf(item(squat, 6.0, 10.0, 6.0, 10.0)))
        fun warned(coach: Coach?) = check(body, Profile(gear = slow, coach = coach)).any { "долгих перестановок" in it.text }
        assertTrue(warned(null))
        assertTrue(warned(Coach(slowChanges = 2)))
        assertTrue(!warned(Coach(slowChanges = 3)))
    }

    @Test
    fun coachProblemsAndOnboarding() {
        assertEquals(emptyList(), Coach().problems())
        assertEquals(1, Coach(slowChanges = -1).problems().size)
        for (bad in listOf(0.0, 0.25, 0.75, 21.0)) assertEquals(1, Coach(weightStep = bad).problems().size, "$bad")
        assertTrue(Profile().needsOnboarding && Profile(coach = Coach(style = " ")).needsOnboarding)
        assertTrue(!Profile(coach = Coach(style = "мягко")).needsOnboarding)
        assertEquals("шаг веса 0,5 кг · долгих перестановок гантелей до 2 · обязательно: разминка, заминка", Coach().rulesText())
    }

    @Test
    fun unknownExerciseIsError() {
        val stranger = ex("чужое")
        val issues = check(plan(main = listOf(item(stranger, null))), Profile())
        assertTrue(issues.any { it.error && "нет в справочнике: ${stranger.id}" == it.text }, issues.issuesText())
    }
}
