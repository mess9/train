package train.core

import kotlinx.serialization.Serializable
import kotlin.uuid.Uuid

/** Подход столбиком: оценка — цвет, [share] — высота, см. [setShares]. `null` — силу подхода не посчитать. */
@Serializable
data class SetMark(val rating: Rating? = null, val share: Double? = null)

/** Подходы тренировки столбиками, по упражнениям в порядке выполнения. `GET /api/stats/bars`. */
@Serializable
data class WorkoutBars(
    val workoutId: Uuid,
    val exercises: List<List<SetMark>> = emptyList(),
    /** Объём побил все прежние тренировки, см. [volumeRecord]. */
    val volumeRecord: Boolean = false,
)

/**
 * Сила подхода долей от личного максимума упражнения на день тренировки: максимум — из прошлого
 * [best] и подходов самой тренировки, так что рекорд — это 1, а у первого раза мера — лучший
 * подход того же дня. Сравниваются только одинаковые единицы. Подхода нет в ответе — его силу
 * не посчитать: нет веса, повторов или веса тела.
 */
fun setShares(sets: List<SetFact>, exercises: Map<Uuid, Exercise>, bodyweight: Double?, best: Records): Map<Uuid, Double> {
    val previous = best.exercises.associate { (it.exerciseId to it.unit) to it.score }
    return sets.filter { it.done && !it.deleted }.mapNotNull { f ->
        scoredSet(f.toDone(f.exerciseId), exercises[f.exerciseId]?.bodyweightFactor, bodyweight)
            ?.takeIf { it.value.isFinite() && it.value > 0 }?.let { f to it }
    }.groupBy { (f, s) -> f.exerciseId to s.unit }.flatMap { (key, scored) ->
        val top = maxOf(scored.maxOf { it.second.value }, previous[key] ?: previous[key.first to null] ?: 0.0)
        scored.map { (f, s) -> f.id to s.value / top }
    }.toMap()
}

/** Целевой подход долей от рекорда упражнения — высота столбика плана; `null` — сравнить не с чем. */
fun targetShare(target: TargetSet, type: RecordType, exercise: Exercise?, bodyweight: Double?, best: Records): Double? {
    val set = DoneSet(1, type, weight = target.weight, reps = target.repsMax ?: target.repsMin, extraWeight = target.extraWeight, seconds = target.seconds)
    val score = scoredSet(set, exercise?.bodyweightFactor, bodyweight)?.takeIf { it.value.isFinite() } ?: return null
    val top = best.exercises.firstOrNull { it.exerciseId == exercise?.id && (it.unit == score.unit || it.unit == null) }?.score ?: return null
    return if (top > 0) (score.value / top).coerceAtMost(1.0) else null
}

/**
 * Столбики тренировок [ids] (без них — всех). Максимум на день тренировки складывается из
 * всего прошлого, поэтому [workouts] и [sets] нужны целиком, а не за период. Вес тела — как в [records].
 */
fun workoutBars(
    workouts: List<Workout>,
    sets: List<SetFact>,
    exercises: Map<Uuid, Exercise>,
    measurements: List<Measurement> = emptyList(),
    ids: Set<Uuid>? = null,
): List<WorkoutBars> {
    val firstWeight = measurements.filter { it.type == BODYWEIGHT && !it.deleted }.minByOrNull { it.measuredAt }?.value
    val byWorkout = sets.filter { it.done && !it.deleted }.groupBy { it.workoutId }
    val volumes = workoutVolumes(workouts, sets, exercises, measurements).associate { it.workoutId to it.volumeKg }
    var best = Records()
    var volume: Double? = null
    val out = mutableListOf<WorkoutBars>()
    workouts.filter { !it.deleted }.sortedBy { it.startedAt }.forEach { w ->
        val done = byWorkout[w.id].orEmpty().sortedWith(compareBy({ it.doneAt }, { it.setNo }))
        val kg = volumes[w.id] ?: 0.0
        if (ids == null || w.id in ids) {
            val shares = setShares(done, exercises, bodyweightFor(w, measurements) ?: firstWeight, best)
            out += WorkoutBars(
                w.id,
                done.groupBy { it.exerciseId }.values.map { facts -> facts.map { SetMark(it.rating, shares[it.id]) } },
                volume?.let { kg > it } ?: false,
            )
        }
        if (kg > (volume ?: 0.0)) volume = kg
        val today = records(listOf(w), done, exercises, measurements).exercises
        best = Records((best.exercises + today).groupBy { it.exerciseId to it.unit }.values.map { b -> b.maxBy { it.score } })
    }
    return out
}
