package train.client

import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.content.ByteArrayContent
import io.ktor.http.content.OutgoingContent
import io.ktor.http.content.TextContent
import io.ktor.http.encodeURLParameter
import kotlinx.datetime.LocalDate
import kotlin.time.Instant
import kotlinx.serialization.serializer
import train.core.API_KEY_HEADER
import train.core.API_PREFIX
import train.core.ApiError
import train.core.ApiKey
import train.core.Comparison
import train.core.Exercise
import train.core.ExerciseCreate
import train.core.ExerciseHistory
import train.core.ExercisePatch
import train.core.HealthExcluded
import train.core.HealthExclusion
import train.core.HealthExclusionCreate
import train.core.HealthReport
import train.core.HealthUpload
import train.core.HealthUploaded
import train.core.JournalEntry
import train.core.JournalPut
import train.core.KeyCreate
import train.core.KeyCreated
import train.core.Me
import train.core.Measurement
import train.core.OP_ID_HEADER
import train.core.Photo
import train.core.PhotoPatch
import train.core.Plan
import train.core.PlanPut
import train.core.Profile
import train.core.Records
import train.core.Purged
import train.core.ServerInfo
import train.core.SetFact
import train.core.Stats
import train.core.SourceExercise
import train.core.SyncPut
import train.core.Trash
import train.core.TrainJson
import train.core.User
import train.core.UserCreate
import train.core.UserCreated
import train.core.WeekSummary
import train.core.WorkoutBars
import train.core.WorkoutVolume
import train.core.Workout
import train.core.WorkoutDetail
import kotlin.uuid.Uuid

/** Ответ не 2xx. [message] — `error` из тела, если сервер его прислал. */
class ApiException(val status: Int, message: String) : Exception(message)

/** Итог записи, которую сервер может отклонить по версии (ADR 0007). */
sealed interface PutResult<T> {
    data class Accepted<T>(val record: T) : PutResult<T>

    /** `409`: у сервера другая версия — вот она; [opId] — её операция, если сервер назвал. */
    data class Conflict<T>(val current: T, val opId: Uuid? = null) : PutResult<T>
}

/**
 * Клиент API для CLI и приложения. Движок HTTP выбирает вызывающий: Java в CLI, fetch в браузере.
 * [extraHeaders] — например, сервисный токен Cloudflare Access у CLI.
 */
class ApiClient(
    private val http: HttpClient,
    /** Адрес сервера. Меняется у APK: сервер задаёт ссылка подключения, а клиент уже создан. */
    var baseUrl: String,
    var key: String? = null,
    private val extraHeaders: Map<String, String> = emptyMap(),
) {
    private val root get() = baseUrl.trimEnd('/')
    private val api get() = root + API_PREFIX

    suspend fun info(): ServerInfo = get("/info")

    suspend fun me(): Me = get("/me")

    // Ключи

    suspend fun createKey(label: String?): KeyCreated = send(HttpMethod.Post, "/keys", KeyCreate(label))

    suspend fun keys(): List<ApiKey> = get("/keys")

    suspend fun revokeKey(id: Uuid) = call(HttpMethod.Delete, "/keys/$id")

    // Админ (ADR 0011)

    suspend fun users(): List<User> = get("/admin/users")

    /** Новый пользователь и его первый ключ: ключ показывается один раз. */
    suspend fun createUser(body: UserCreate): UserCreated = send(HttpMethod.Post, "/admin/users", body)

    // Справочник и источник

    suspend fun exercises(q: String? = null): List<Exercise> = get("/exercises" + query("q" to q))

    suspend fun exercise(id: Uuid): Exercise = get("/exercises/$id")

    suspend fun createExercise(body: ExerciseCreate): Exercise = send(HttpMethod.Post, "/exercises", body)

    suspend fun patchExercise(id: Uuid, body: ExercisePatch): Exercise = send(HttpMethod.Patch, "/exercises/$id", body)

    /** Подходы последней тренировки с каждым упражнением; [exclude] — текущая тренировка. */
    suspend fun lastSets(ids: Collection<Uuid>, exclude: Uuid? = null): List<SetFact> =
        get("/exercises/last-sets" + query("ids" to ids.joinToString(","), "exclude" to exclude?.toString()))

    suspend fun searchSource(q: String? = null, limit: Int? = null): List<SourceExercise> =
        get("/source/exercises" + query("q" to q, "limit" to limit?.toString()))

    suspend fun sourceExercise(id: String): SourceExercise = get("/source/exercises/${id.encodeURLParameter()}")

    // Планы

    suspend fun plans(from: LocalDate? = null, to: LocalDate? = null): List<Plan> =
        get("/plans" + query("from" to from?.toString(), "to" to to?.toString()))

    suspend fun plan(id: Uuid): Plan = get("/plans/$id")

    /** Начатый план сервер не меняет — [PutResult.Conflict] с текущим состоянием. */
    suspend fun putPlan(id: Uuid, body: PlanPut): PutResult<Plan> = put("/plans/$id", body)

    suspend fun deletePlan(id: Uuid) = call(HttpMethod.Delete, "/plans/$id")

    // Тренировки

    suspend fun workouts(from: LocalDate? = null, to: LocalDate? = null): List<Workout> =
        get("/workouts" + query("from" to from?.toString(), "to" to to?.toString()))

    suspend fun workout(id: Uuid): WorkoutDetail = get("/workouts/$id")

    suspend fun putWorkout(body: SyncPut<Workout>): PutResult<Workout> = put("/workouts/${body.data.id}", body)

    suspend fun putSet(body: SyncPut<SetFact>): PutResult<SetFact> =
        put("/workouts/${body.data.workoutId}/sets/${body.data.id}", body)

    /**
     * Забрать идущую тренировку на это устройство (заголовок `X-Device` в [extraHeaders]): прежнее
     * получит `423` на запись, его неотправленное в неё не попадёт.
     */
    suspend fun takeWorkout(id: Uuid): WorkoutDetail = decode(call(HttpMethod.Post, "/workouts/$id/take"))

    suspend fun compare(workoutId: Uuid): Comparison = get("/workouts/$workoutId/compare")

    suspend fun records(ids: Collection<Uuid>? = null, exclude: Uuid? = null): Records =
        get("/records" + query("ids" to ids?.joinToString(","), "exclude" to exclude?.toString()))

    /**
     * Удалить тренировку насовсем, мимо корзины: подходы и их история стираются, замеры и фото
     * остаются без привязки, начатый ею план — снова не начат.
     */
    suspend fun eraseWorkout(id: Uuid) = call(HttpMethod.Delete, "/workouts/$id")

    /** Сводка за период: мышцы, участки тела, минуты по дням. Без дат — последние 30 дней. */
    suspend fun stats(from: LocalDate? = null, to: LocalDate? = null): Stats =
        get("/stats" + query("from" to from?.toString(), "to" to to?.toString()))

    /** Объём каждой тренировки за период; без дат — последние 120 дней. */
    suspend fun volumes(from: LocalDate? = null, to: LocalDate? = null): List<WorkoutVolume> =
        get("/stats/volumes" + query("from" to from?.toString(), "to" to to?.toString()))

    /** Подходы каждой тренировки столбиками за период; без дат — последние 120 дней. */
    suspend fun bars(from: LocalDate? = null, to: LocalDate? = null): List<WorkoutBars> =
        get("/stats/bars" + query("from" to from?.toString(), "to" to to?.toString()))

    /** Недели с понедельника, старые сначала. Без дат — восемь недель по текущую. */
    suspend fun weeks(from: LocalDate? = null, to: LocalDate? = null): List<WeekSummary> =
        get("/stats/weeks" + query("from" to from?.toString(), "to" to to?.toString()))

    /**
     * История упражнений; без [ids] — упражнения основных блоков за месяц. [since] — все
     * тренировки с этого дня целиком вместо [recent] последних.
     */
    suspend fun history(ids: Collection<Uuid> = emptyList(), recent: Int? = null, since: LocalDate? = null): List<ExerciseHistory> =
        get("/history" + query("ids" to ids.joinToString(",").ifEmpty { null }, "recent" to recent?.toString(), "since" to since?.toString()))

    // Журнал тренера (ADR 0014)

    /** [active] — только непересмотренные решения; [deleted] — только из корзины. */
    suspend fun journal(
        from: LocalDate? = null, to: LocalDate? = null, exercise: Uuid? = null, limit: Int? = null,
        active: Boolean = false, deleted: Boolean = false,
    ): List<JournalEntry> = get(
        "/journal" + query(
            "from" to from?.toString(), "to" to to?.toString(), "exercise" to exercise?.toString(), "limit" to limit?.toString(),
            "active" to active.takeIf { it }?.toString(), "deleted" to deleted.takeIf { it }?.toString(),
        ),
    )

    suspend fun putJournal(id: Uuid, body: JournalPut): JournalEntry = send(HttpMethod.Put, "/journal/$id", body)

    suspend fun deleteJournal(id: Uuid) = call(HttpMethod.Delete, "/journal/$id")

    suspend fun restoreJournal(id: Uuid): JournalEntry = send(HttpMethod.Post, "/journal/$id/restore", null as String?)

    // Сон, пульс, шаги с телефона (ADR 0015)

    /** Новые и изменённые записи Health Connect, ID удалённых. Повтор пачки ничего не меняет. */
    suspend fun uploadHealth(body: HealthUpload): HealthUploaded = send(HttpMethod.Post, "/health/records", body)

    /** Дни подряд, старые сначала. Без дат — последние 14 дней. */
    suspend fun health(from: LocalDate? = null, to: LocalDate? = null): HealthReport =
        get("/health" + query("from" to from?.toString(), "to" to to?.toString()))

    suspend fun healthExclusions(): List<HealthExclusion> = get("/health/exclusions")

    /** Исключить дни: сохранённые записи удаляются, новые не принимаются. */
    suspend fun excludeHealth(body: HealthExclusionCreate): HealthExcluded = send(HttpMethod.Post, "/health/exclusions", body)

    suspend fun deleteHealthExclusion(id: Uuid) = call(HttpMethod.Delete, "/health/exclusions/$id")

    // Замеры, профиль, корзина

    /** [workout] — только замеры этой тренировки. */
    suspend fun measurements(type: String? = null, from: LocalDate? = null, to: LocalDate? = null, workout: Uuid? = null): List<Measurement> =
        get("/measurements" + query("type" to type, "from" to from?.toString(), "to" to to?.toString(), "workout" to workout?.toString()))

    suspend fun measurement(id: Uuid): Measurement = get("/measurements/$id")

    suspend fun putMeasurement(body: SyncPut<Measurement>): PutResult<Measurement> = put("/measurements/${body.data.id}", body)

    suspend fun profile(): Profile = get("/profile")

    suspend fun putProfile(body: Profile): Profile = send(HttpMethod.Put, "/profile", body)

    // Фото прогресса (ADR 0010)

    suspend fun photos(from: LocalDate? = null, to: LocalDate? = null, workout: Uuid? = null): List<Photo> =
        get("/photos" + query("from" to from?.toString(), "to" to to?.toString(), "workout" to workout?.toString()))

    suspend fun photo(id: Uuid): Photo = get("/photos/$id")

    /**
     * Загрузить фото под [id] от клиента: повтор с тем же файлом ничего не дублирует. [takenAt] —
     * ISO 8601 или `YYYY-MM-DD`; без него — момент загрузки. Тип сервер определяет по содержимому.
     */
    suspend fun uploadPhoto(
        id: Uuid,
        bytes: ByteArray,
        takenAt: String? = null,
        pose: String? = null,
        note: String? = null,
        workoutId: Uuid? = null,
    ): Photo {
        val q = query("takenAt" to takenAt, "pose" to pose, "note" to note, "workoutId" to workoutId?.toString())
        val r = request(HttpMethod.Put, "/photos/$id$q", ByteArrayContent(bytes, ContentType.Application.OctetStream))
        check(r)
        return decode(r.bodyAsText())
    }

    suspend fun uploadPhoto(id: Uuid, bytes: ByteArray, takenAt: Instant, pose: String? = null, note: String? = null, workoutId: Uuid? = null): Photo =
        uploadPhoto(id, bytes, takenAt.toString(), pose, note, workoutId)

    suspend fun photoFile(id: Uuid): ByteArray {
        val r = request(HttpMethod.Get, "/photos/$id/file", null as OutgoingContent?)
        check(r)
        return r.bodyAsBytes()
    }

    suspend fun patchPhoto(id: Uuid, body: PhotoPatch): Photo = send(HttpMethod.Patch, "/photos/$id", body)

    /** В корзину; насовсем — [purgeTrash]. */
    suspend fun deletePhoto(id: Uuid) = call(HttpMethod.Delete, "/photos/$id")

    suspend fun restorePhoto(id: Uuid): Photo = send(HttpMethod.Post, "/photos/$id/restore", null as String?)

    suspend fun trash(): Trash = get("/trash")

    suspend fun purgeTrash(): Purged = send(HttpMethod.Post, "/trash/purge", null as String?)

    /** Своя картинка или гифка упражнения (JPEG, PNG, WebP, GIF) — новый `mediaKey`. */
    suspend fun uploadExerciseMedia(id: Uuid, bytes: ByteArray): Exercise {
        val r = request(HttpMethod.Put, "/exercises/$id/media", ByteArrayContent(bytes, ContentType.Application.OctetStream))
        check(r)
        return decode(r.bodyAsText())
    }

    /** Картинка или гифка упражнения по имени файла, например `0001-2gPfomN.jpg`. */
    suspend fun media(name: String): ByteArray {
        val r = http.request("$root/media/${name.encodeURLParameter()}") { auth() }
        check(r)
        return r.bodyAsBytes()
    }

    /** Любой запрос (`gym api`): [path] — после `/api`, тело — JSON как есть, ответ — текстом. */
    suspend fun raw(method: HttpMethod, path: String, body: String? = null): String = call(method, path, body)

    // Общее

    private suspend inline fun <reified T> get(path: String): T = decode(call(HttpMethod.Get, path))

    private suspend inline fun <reified B, reified T> send(method: HttpMethod, path: String, body: B): T =
        decode(call(method, path, encode(body)))

    /** Запись с возможным `409`: тело конфликта — текущая версия у сервера. */
    private suspend inline fun <reified B, reified T> put(path: String, body: B): PutResult<T> {
        val r = request(HttpMethod.Put, path, encode(body))
        if (r.status.value == 409) {
            val op = r.headers[OP_ID_HEADER]?.let { runCatching { Uuid.parse(it) }.getOrNull() }
            return PutResult.Conflict(TrainJson.decodeFromString(serializer<T>(), r.bodyAsText()), op)
        }
        check(r)
        return PutResult.Accepted(TrainJson.decodeFromString(serializer<T>(), r.bodyAsText()))
    }

    private inline fun <reified B> encode(body: B): String? =
        body?.let { TrainJson.encodeToString(serializer<B>(), it) }

    private inline fun <reified T> decode(text: String): T = TrainJson.decodeFromString(serializer<T>(), text)

    private suspend fun call(method: HttpMethod, path: String, body: String? = null): String {
        val r = request(method, path, body)
        check(r)
        return r.bodyAsText()
    }

    private suspend fun request(method: HttpMethod, path: String, body: String?): HttpResponse =
        request(method, path, body?.let { TextContent(it, ContentType.Application.Json) })

    private suspend fun request(method: HttpMethod, path: String, body: OutgoingContent?): HttpResponse =
        http.request(api + path) {
            this.method = method
            auth()
            if (body != null) setBody(body)
        }

    private fun io.ktor.client.request.HttpRequestBuilder.auth() {
        key?.let { header(API_KEY_HEADER, it) }
        extraHeaders.forEach { (k, v) -> header(k, v) }
    }

    private suspend fun check(r: HttpResponse) {
        val status = r.status.value
        if (status in 200..299) return
        if (status == 0 || status in 300..399) {
            // Cloudflare Access уводит на страницу входа: нужен сервисный токен или вход в браузере.
            // В браузере без перехода по редиректу fetch отдаёт статус 0 (opaqueredirect)
            throw ApiException(status, "редирект на ${r.headers[HttpHeaders.Location] ?: "?"} — нужен вход в Cloudflare Access")
        }
        val text = r.bodyAsText()
        val message = runCatching { TrainJson.decodeFromString(ApiError.serializer(), text).error }.getOrNull()
            ?: text.take(300).ifBlank { r.status.description }
        throw ApiException(status, message)
    }

    private fun query(vararg params: Pair<String, String?>): String =
        params.filter { !it.second.isNullOrEmpty() }
            .joinToString("&") { (k, v) -> "$k=${v!!.encodeURLParameter()}" }
            .let { if (it.isEmpty()) "" else "?$it" }

}
