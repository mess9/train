package train.core

import kotlinx.datetime.LocalDate
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonClassDiscriminator
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant
import kotlin.uuid.Uuid

/** Что измеряется в подходе. Дистанция — потом. */
@Serializable
enum class RecordType {
    WEIGHT_REPS,
    /** Повторы, опционально с доп. весом (`extraWeight`). */
    REPS,
    TIME,
    WEIGHT_TIME;

    val usesWeight get() = this == WEIGHT_REPS || this == WEIGHT_TIME
    val usesReps get() = this == WEIGHT_REPS || this == REPS
    val usesExtraWeight get() = this == REPS
    val usesSeconds get() = this == TIME || this == WEIGHT_TIME
}

@Serializable
enum class Rating { EASY, NORMAL, HARD }

/** Роль — свойство места в тренировке, не упражнения. */
@Serializable
enum class BlockRole { WARMUP, MAIN, COOLDOWN }

/** Упражнение справочника. */
@Serializable
data class Exercise(
    val id: Uuid,
    val nameRu: String,
    val nameEn: String? = null,
    /** ID записи в источнике (exercises-dataset). */
    val sourceId: String? = null,
    val musclesPrimary: List<String> = emptyList(),
    val musclesSecondary: List<String> = emptyList(),
    val equipment: String? = null,
    /** Снарядов: 1 или 2 (две гантели). Вес в подходе — одного снаряда. */
    val implements: Int = 1,
    /** Тип записи по умолчанию; в плане и тренировке меняется на месте. */
    val recordType: RecordType = RecordType.WEIGHT_REPS,
    /** Повторы «на сторону» — на каждую сторону. */
    val perSide: Boolean = false,
    /**
     * Какую долю собственного веса поднимаешь в повторе: отжимания ≈ 0,65, подтягивания ≈ 1,
     * брусья ≈ 0,9, присед без веса ≈ 0,7. Входит в объём. `null` или 0 — собственный вес не считается.
     */
    val bodyweightFactor: Double? = null,
    /**
     * Медиа: `0001-2gPfomN` — из датасета, `own-…` — своя картинка или гифка (`gym exercise media`).
     * Картинка — `/media/<key>.jpg`, анимация — `/media/<key>.gif`; у своей это один и тот же файл.
     */
    val mediaKey: String? = null,
    val instructions: List<String> = emptyList(),
    /** Из общего справочника — его видят все, правит админ; иначе — своё упражнение (ADR 0011). */
    val shared: Boolean = false,
)

/** Профиль: его читает агент, когда подбирает веса и упражнения. */
@Serializable
data class Profile(
    val name: String? = null,
    /** Оборудование свободным текстом: турник, доска, правила; гантели — в [gear]. */
    val equipment: String? = null,
    /** Разборные гантели: грифы и блины с фактическим весом (ADR 0017). */
    val gear: Gear? = null,
    val notes: String? = null,
    val vibration: Boolean = false,
    /** Пресеты таймера в шапке тренировки, секунды по возрастанию; пусто — [DEFAULT_TIMER_PRESETS]. */
    val timerPresets: List<Int> = emptyList(),
    /** Рост, см. В объём не входит (в нём нет расстояния), агент видит его рядом с весом тела. */
    val heightCm: Double? = null,
    /** Дата рождения: возраст для процента жира по складкам ([bodyFatJp3]). */
    val birthDate: LocalDate? = null,
    /**
     * Корзины программы: по ним [checkPlan] считает упражнения плана (ADR 0018). `null` при записи —
     * прежние: приложение старой версии их не знает и не должно стереть.
     */
    val baskets: List<Basket>? = null,
    /** Характер тренера и правила плана (ADR 0019). `null` при записи — прежние, как у [baskets]; сбросить — `{}`. */
    val coach: Coach? = null,
)

/**
 * Корзина — упражнения одного движения: ноги, жим, тяга, кор. [even] — в плане упражнений этой
 * корзины столько же, сколько в других таких же; `false` — только подпись (связка, руки).
 */
@Serializable
data class Basket(val name: String, val exerciseIds: List<Uuid>, val even: Boolean = true)

/** Ошибки корзин: пустые и повторные имена, упражнение в двух корзинах. Пусто — годны. */
fun List<Basket>.problems(): List<String> {
    val baskets = this
    return buildList {
        if (baskets.any { it.name.isBlank() }) add("у корзины пустое имя")
        baskets.groupBy { it.name.trim() }.filter { it.value.size > 1 }.keys.forEach { add("корзина «$it» дважды") }
        baskets.flatMap { b -> b.exerciseIds.distinct().map { it to b.name } }.groupBy({ it.first }, { it.second })
            .filter { it.value.size > 1 }.forEach { (id, names) -> add("$id в корзинах ${names.joinToString(", ")}") }
    }
}

/**
 * Запись, которую телефон синхронизирует по ADR 0007: `rev` считает сервер.
 * В очереди хранится полиморфно; дискриминатор не `type` — это поле есть у замера.
 */
@OptIn(ExperimentalSerializationApi::class)
@JsonClassDiscriminator("kind")
@Serializable
sealed interface SyncRecord {
    val id: Uuid
    val rev: Long
    val deleted: Boolean

    fun withRev(rev: Long): SyncRecord
}

/** Тело `PUT` синхронизируемой записи. Новая запись — `baseRev = 0`. */
@Serializable
data class SyncPut<T>(val data: T, val baseRev: Long, val opId: Uuid)

/** Тип замера собственного веса: в объём идёт [bodyweightFor]. */
const val BODYWEIGHT = "weight"

@Serializable
@SerialName("measurement")
data class Measurement(
    override val id: Uuid,
    /** Например [BODYWEIGHT], `waist`. */
    val type: String,
    val value: Double,
    val unit: String,
    val measuredAt: Instant,
    /** Замер сделан на этой тренировке — обычно сразу после неё ([workoutForMeasurement]). */
    val workoutId: Uuid? = null,
    override val rev: Long = 0,
    override val deleted: Boolean = false,
) : SyncRecord {
    override fun withRev(rev: Long) = copy(rev = rev)
}

/**
 * Вес тела для объёма и оценок тренировки: взвешивание на этой тренировке, иначе последнее до её
 * старта, иначе первое после — приблизительный объём лучше неизвестного. `null` — взвешиваний нет
 * совсем, в объёме это ноль. Взвешивание сразу после тренировки ближе к весу на ней, чем недельной давности.
 */
fun bodyweightFor(workout: Workout, measurements: List<Measurement>): Double? {
    val weights = measurements.filter { it.type == BODYWEIGHT && !it.deleted }
    return (weights.filter { it.workoutId == workout.id }.maxByOrNull { it.measuredAt }
        ?: weights.filter { it.measuredAt <= workout.startedAt }.maxByOrNull { it.measuredAt }
        ?: weights.minByOrNull { it.measuredAt })?.value
}

/** Сколько после завершения замер ещё относится к тренировке. */
val MEASUREMENT_AFTER_WORKOUT = 3.hours

/**
 * К какой тренировке привязать замер в момент [at]: к идущей или к завершённой не раньше
 * [MEASUREMENT_AFTER_WORKOUT] назад, самой поздней. `null` — замер сам по себе.
 */
fun workoutForMeasurement(workouts: Collection<Workout>, at: Instant): Uuid? = workouts
    .filter { !it.deleted && it.startedAt <= at && (it.finishedAt == null || at - it.finishedAt <= MEASUREMENT_AFTER_WORKOUT) }
    .filter { it.finishedAt != null || at - it.startedAt <= 12.hours }
    .maxByOrNull { it.startedAt }?.id
