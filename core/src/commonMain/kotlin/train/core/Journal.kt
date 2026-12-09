package train.core

import kotlinx.datetime.LocalDate
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonTransformingSerializer
import kotlin.time.Instant
import kotlin.uuid.Uuid

/**
 * Запись журнала тренера (ADR 0014): решение по тренировке, упражнению или программе, его
 * обоснование и условие пересмотра. Пишет агент после разбора и при плане; следующая сессия
 * продолжает решения, а не выводит их заново. Запись про упражнение ([exerciseIds]) видна в его
 * истории. Решение не переписывают: пересмотр — новая запись с [revises]; старые становятся
 * пересмотренными ([revisedBy]) и из действующих уходят. Одна запись может закрыть несколько
 * решений — так действующих остаётся мало. Телефон журнал не синхронизирует.
 */
@Serializable
data class JournalEntry(
    val id: Uuid,
    /** День, к которому относится решение: обычно день разобранной тренировки. */
    val date: LocalDate,
    /** Что решено. */
    val decision: String,
    /** Почему: факт (цифры, оценки), слова владельца, правило профиля. */
    val reason: String,
    /** Когда пересмотреть: условие по факту или дата. */
    val review: String,
    val workoutId: Uuid? = null,
    val planId: Uuid? = null,
    val exerciseIds: List<Uuid> = emptyList(),
    /** Какие решения эта запись пересматривает. */
    @Serializable(with = RevisesSerializer::class)
    val revises: List<Uuid> = emptyList(),
    /** Запись, которая пересмотрела это решение; считает сервер. `null` — решение действует. */
    val revisedBy: Uuid? = null,
    val createdAt: Instant,
    /** Не `null` — запись в корзине. */
    val deletedAt: Instant? = null,
)

/** Создать запись или исправить опечатку в ней. Все три текста обязательны. */
@Serializable
data class JournalPut(
    val date: LocalDate,
    val decision: String,
    val reason: String,
    val review: String,
    val workoutId: Uuid? = null,
    val planId: Uuid? = null,
    val exerciseIds: List<Uuid> = emptyList(),
    /** Пустой список не уходит: запись без пересмотра примет и сервер, где `revises` ещё одна ссылка. */
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    @Serializable(with = RevisesSerializer::class)
    val revises: List<Uuid> = emptyList(),
)

/**
 * `revises` — список; одиночный id и `null` от клиентов, собранных до списка, читаются как
 * список из одного и пустой.
 */
object RevisesSerializer : JsonTransformingSerializer<List<Uuid>>(ListSerializer(Uuid.serializer())) {
    override fun transformDeserialize(element: JsonElement): JsonElement = when (element) {
        is JsonNull -> JsonArray(emptyList())
        is JsonPrimitive -> JsonArray(listOf(element))
        else -> element
    }
}
