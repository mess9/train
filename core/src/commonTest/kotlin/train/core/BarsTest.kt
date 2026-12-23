package train.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.days

class BarsTest {
    private val ex = exercise("Жим")
    private val item = item(ex, TargetSet(), TargetSet())
    private val catalog = mapOf(ex.id to ex)

    private fun day(n: Int) = workout(block(item)).let { it.copy(startedAt = T0 + n.days) }

    /** При 30 повторах оценка Эпли — ровно два веса: доли считаются в уме. */
    private fun Workout.set(no: Int, kg: Double?, rating: Rating? = null) = fact(item, no, weight = kg, reps = 30).copy(rating = rating)

    private fun WorkoutBars.shares() = exercises.map { sets -> sets.map { it.share } }

    @Test
    fun shareIsMeasuredByPersonalBestOfThatDay() {
        val (first, second, third) = listOf(day(0), day(3), day(6))
        val sets = listOf(
            first.set(1, 10.0, Rating.EASY), first.set(2, 8.0),
            second.set(1, 20.0), second.set(2, 15.0),
            third.set(1, 10.0),
        )
        val bars = workoutBars(listOf(third, first, second), sets, catalog)
        assertEquals(listOf(first.id, second.id, third.id), bars.map { it.workoutId })
        // Первый раз — от лучшего подхода дня; поздний рекорд прошлое не меняет
        assertEquals(listOf(listOf(1.0, 0.8)), bars[0].shares())
        assertEquals(listOf(listOf(1.0, 0.75)), bars[1].shares())
        assertEquals(listOf(listOf(0.5)), bars[2].shares())
        assertEquals(Rating.EASY, bars[0].exercises[0][0].rating)
        // Объём: у первой сравнить не с чем, вторая больше, третья меньше
        assertEquals(listOf(false, true, false), bars.map { it.volumeRecord })
        assertEquals(listOf(bars[2]), workoutBars(listOf(first, second, third), sets, catalog, ids = setOf(third.id)))
    }

    @Test
    fun unknownScoreHasNoShareAndSkippedSetsAreNotDrawn() {
        val w = day(0)
        val bars = workoutBars(listOf(w), listOf(w.set(1, null), w.set(2, 10.0).copy(done = false)), catalog).single()
        assertNull(bars.exercises.single().single().share)
        assertEquals(emptyList(), workoutBars(listOf(day(1)), emptyList(), catalog).single().exercises)
    }

    @Test
    fun differentUnitsAreNotCompared() {
        val plank = exercise("Планка", type = RecordType.WEIGHT_TIME)
        val row = item(plank, TargetSet())
        val before = workout(block(row))
        val next = workout(block(row)).copy(startedAt = T0 + 1.days)
        val sets = listOf(before.fact(row, 1, weight = 5.0, seconds = 60), next.fact(row, 1, seconds = 30))
        assertEquals(listOf(listOf(1.0)), workoutBars(listOf(before, next), sets, mapOf(plank.id to plank)).last().shares())
    }
}
