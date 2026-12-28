package train.server

import io.quarkiverse.mcp.server.ImageContent
import io.quarkiverse.mcp.server.TextContent
import io.quarkiverse.mcp.server.Tool
import io.quarkiverse.mcp.server.Tool.Annotations
import io.quarkiverse.mcp.server.ToolArg
import io.quarkiverse.mcp.server.ToolCallException
import io.quarkiverse.mcp.server.ToolManager
import io.quarkiverse.mcp.server.ToolResponse
import io.quarkus.security.identity.SecurityIdentity
import io.vertx.core.json.JsonObject as VertxJson
import jakarta.enterprise.context.ApplicationScoped
import jakarta.ws.rs.WebApplicationException
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.serialization.SerializationStrategy
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.jboss.logging.Logger
import train.core.AGENT_TEXT_LEGEND
import train.core.AgentSource
import train.core.ApiError
import train.core.BODYWEIGHT
import train.core.BlockRole
import train.core.Exercise
import train.core.ExerciseCreate
import train.core.ExercisePatch
import train.core.Gear
import train.core.JournalPut
import train.core.Me
import train.core.Measurement
import train.core.Plan
import train.core.Photo
import train.core.PlanPut
import train.core.Profile
import train.core.SetFact
import train.core.SyncPut
import train.core.TrainJson
import train.core.briefText
import train.core.coachRules
import train.core.compareText
import train.core.decodePlan
import train.core.decodeStrict
import train.core.dm
import train.core.dmy
import train.core.issuesText
import train.core.journalText
import train.core.newId
import train.core.planIssues
import train.core.planReport
import train.core.present
import train.core.setupReport
import train.core.toText
import train.core.weekday
import train.core.weightsReport
import java.io.File
import java.util.Base64
import kotlin.time.Clock
import kotlin.time.Instant
import kotlin.uuid.Uuid

private const val FROM = "с даты, YYYY-MM-DD"
private const val TO = "по дату включительно, YYYY-MM-DD"

/** Картинки, которые понимают модели; HEIC среди них нет. */
private val PHOTO_TYPES = setOf("image/jpeg", "image/png", "image/webp")

/** Предел провайдеров — 5 МБ в base64. Приложение сжимает снимки заметно меньше. */
private const val PHOTO_MAX_BYTES = 3_700_000L

/** Данные для текстов агента — из ресурсов API: фильтр по владельцу ключа у них свой. */
@ApplicationScoped
class ServerSource(
    private val profiles: ProfileResource,
    private val exercises: ExerciseResource,
    private val measurements: MeasurementResource,
    private val plans: PlanResource,
    private val journal: JournalResource,
    private val stats: StatsResource,
    private val workouts: WorkoutResource,
    private val history: HistoryResource,
    private val health: HealthResource,
) : AgentSource {
    override suspend fun profile() = profiles.get()

    override suspend fun exercise(id: Uuid): Exercise? = try {
        exercises.get(id.toString())
    } catch (e: WebApplicationException) {
        if (e.response.status == 404) null else throw e
    }

    override suspend fun bodyweights() = measurements.list(BODYWEIGHT, null, null, null)
    override suspend fun plans(from: LocalDate) = plans.list(from.toString(), null)
    override suspend fun journal(from: LocalDate?, active: Boolean) = journal.list(from?.toString(), null, null, active, null, null)
    override suspend fun weeks(from: LocalDate, to: LocalDate) = stats.weeks(from.toString(), to.toString())
    override suspend fun workouts(from: LocalDate) = workouts.list(from.toString(), null)
    override suspend fun history(since: LocalDate) = history.get(null, null, since.toString())
    override suspend fun compare(workoutId: Uuid) = workouts.compare(workoutId.toString())
    override suspend fun health(from: LocalDate, to: LocalDate) = health.report(from.toString(), to.toString())
}

/**
 * Инструменты тренера для агента без CLI (ADR 0020). Имя — команда `gym` через подчёркивание, имена
 * параметров — её опции: skill и подсказки общие, [McpCall.text] меняет в них команды на инструменты.
 * Необратимого (стереть насовсем, ключи, пользователи) здесь нет.
 */
@ApplicationScoped
class McpTools(
    private val call: McpCall,
    private val source: ServerSource,
    private val profiles: ProfileResource,
    private val exercises: ExerciseResource,
    private val sourceExercises: SourceResource,
    private val measurements: MeasurementResource,
    private val plans: PlanResource,
    private val journal: JournalResource,
    private val stats: StatsResource,
    private val workouts: WorkoutResource,
    private val history: HistoryResource,
    private val health: HealthResource,
    private val photos: PhotoResource,
    private val days: Days,
) {
    @Tool(
        description = "Методика тренера: как составлять план, разбирать тренировку, подбирать веса, формат плана. " +
            "Прочитай один раз в начале разговора, до первого плана или разбора.",
        annotations = Annotations(title = "Методика", readOnlyHint = true, destructiveHint = false, openWorldHint = false),
    )
    fun guide(
        @ToolArg(description = "пусто — основное; body — вес, складки, процент жира; catalog — завести или поправить упражнение", required = false) topic: String?,
    ): String = call.text {
        val file = when (topic?.trim()?.removeSuffix(".md")?.ifEmpty { null }) {
            null, "SKILL" -> "SKILL"
            "body" -> "body"
            "catalog" -> "catalog"
            else -> throw ToolCallException("нет темы «$topic»: пусто, body или catalog")
        }
        GUIDE_INTRO + javaClass.getResource("/skill/$file.md")!!.readText().replace("\r\n", "\n").replace(FRONT_MATTER, "")
    }

    @Tool(
        description = "Сводка — с неё начинай: сегодняшняя дата, профиль и характер тренера, планы, журнал решений, программа, " +
            "недели, сон, последняя и неразобранные тренировки, история упражнений.",
        annotations = Annotations(title = "Сводка", readOnlyHint = true, destructiveHint = false, openWorldHint = false),
    )
    fun brief(
        @ToolArg(description = "окно журнала, тренировок и истории в днях, 1–365", defaultValue = "30") days: Int,
        @ToolArg(description = "сколько недель, 1–104", defaultValue = "8") weeks: Int,
    ): String = call.text {
        val today = this.days.today()
        "сегодня ${today.weekday()} ${today.dmy()} ($today)\n\n" + source.briefText(today, days.within("days", 1..365), weeks.within("weeks", 1..104))
    }

    // Тренировки

    @Tool(
        name = "workout_list", description = "Тренировки, новые сначала: день, основные блоки, id. Без дат — за 60 дней.",
        annotations = Annotations(title = "Тренировки", readOnlyHint = true, destructiveHint = false, openWorldHint = false),
    )
    fun workoutList(
        @ToolArg(description = FROM, required = false) from: String?,
        @ToolArg(description = TO, required = false) to: String?,
    ): String = call.text {
        val start = from ?: days.today().minus(DatePeriod(days = 59)).toString().takeIf { to == null }
        workouts.list(start, to).joinToString("\n") { w ->
            val blocks = w.layout.blocks.filter { it.role == BlockRole.MAIN }.mapNotNull { it.title }.joinToString(", ")
            listOfNotNull(
                "${w.date?.weekday() ?: ""} ${w.date?.dmy() ?: ""}".trim(), blocks.ifEmpty { null }, "идёт".takeIf { w.active }, "id ${w.id}",
            ).joinToString(" · ")
        }.ifEmpty { "тренировок нет" }
    }

    @Tool(
        description = "Разбор тренировки: план против факта, подходы, оценки, прошлые результаты, комментарий владельца.",
        annotations = Annotations(title = "План против факта", readOnlyHint = true, destructiveHint = false, openWorldHint = false),
    )
    fun compare(
        @ToolArg(description = "id тренировки") workout: String,
        @ToolArg(description = "с заметками плана к упражнениям", defaultValue = "false") notes: Boolean,
    ): String = call.text { AGENT_TEXT_LEGEND + "\n\n" + source.compareText(workouts.compare(workout), notes) }

    @Tool(
        description = "История упражнений: последние тренировки целиком, ранние — лучшая за месяц, рекорд, плато, решения журнала.",
        annotations = Annotations(title = "История упражнений", readOnlyHint = true, destructiveHint = false, openWorldHint = false),
    )
    fun history(
        @ToolArg(description = "id упражнений; пусто — упражнения основных блоков за месяц", required = false) ids: List<String>?,
        @ToolArg(description = "сколько последних тренировок целиком, по умолчанию 8", required = false) recent: Int?,
        @ToolArg(description = "вместо recent: все тренировки с этого дня, YYYY-MM-DD", required = false) since: String?,
    ): String = call.text { history.get(ids?.joinToString(","), recent, since).toText().ifEmpty { "нет истории" } }

    @Tool(
        description = "Недели с понедельника: тренировки, минуты, оценки, объём, вес, группы мышц. Без дат — восемь.",
        annotations = Annotations(title = "Недели", readOnlyHint = true, destructiveHint = false, openWorldHint = false),
    )
    fun weeks(
        @ToolArg(description = "день первой недели, YYYY-MM-DD", required = false) from: String?,
        @ToolArg(description = "день последней недели, YYYY-MM-DD", required = false) to: String?,
    ): String = call.text { stats.weeks(from, to).toText() }

    @Tool(
        name = "health_days", description = "Сон, пульс ночью, SpO2, шаги по дням с телефона.",
        annotations = Annotations(title = "Сон и шаги", readOnlyHint = true, destructiveHint = false, openWorldHint = false),
    )
    fun healthDays(
        @ToolArg(description = "сколько дней по сегодня, 1–366", defaultValue = "14") days: Int,
    ): String = call.text {
        val today = this.days.today()
        health.report(today.minus(DatePeriod(days = days.within("days", 1..366) - 1)).toString(), today.toString()).toText()
    }

    // Планы

    @Tool(
        name = "plan_list", description = "Планы по дате: день, название, статус, id. Без дат — с недели назад.",
        annotations = Annotations(title = "Планы", readOnlyHint = true, destructiveHint = false, openWorldHint = false),
    )
    fun planList(
        @ToolArg(description = FROM, required = false) from: String?,
        @ToolArg(description = TO, required = false) to: String?,
    ): String = call.text {
        val start = from ?: days.today().minus(DatePeriod(days = 7)).toString().takeIf { to == null }
        plans.list(start, to).joinToString("\n") { it.line() }.ifEmpty { "планов нет" }
    }

    @Tool(
        name = "plan_get", description = "План целиком, JSON. Его можно поправить и отправить обратно в plan_put.",
        annotations = Annotations(title = "План", readOnlyHint = true, destructiveHint = false, openWorldHint = false),
    )
    fun planGet(@ToolArg(description = "id плана") id: String): String = call.json(Plan.serializer()) { plans.get(id) }

    @Tool(
        name = "plan_check", description = "Проверить состав плана без записи: блоки, шаг веса, гантели, перестановки, корзины. Нужен plan или id.",
        annotations = Annotations(title = "Проверить план", readOnlyHint = true, destructiveHint = false, openWorldHint = false),
    )
    fun planCheck(
        @ToolArg(description = "план, формат — в guide", required = false) plan: Map<String, Any?>?,
        @ToolArg(description = "id записанного плана", required = false) id: String?,
    ): String = call.text {
        val (planId, body) = when {
            plan != null -> decodePlan(plan.jsonText())
            id != null -> plans.get(id).let { it.id to PlanPut(it.date, it.title, it.body) }
            else -> throw ToolCallException("нужен plan или id")
        }
        source.planIssues(body.body, planId).issuesText().ifEmpty { "состав в порядке" }
    }

    @Tool(
        name = "plan_put",
        description = "Создать или заменить план — он сразу появится в приложении владельца. Сначала проверяется состав: с ошибками план " +
            "не записывается. Начатый план не меняется — нужен новый.",
        annotations = Annotations(title = "Записать план", destructiveHint = true, openWorldHint = false),
    )
    fun planPut(
        @ToolArg(description = "план: {date: YYYY-MM-DD, title, body: {blocks, note, equipment}}; формат блоков и подходов — в guide") plan: Map<String, Any?>,
        @ToolArg(description = "id плана, который заменить; пусто — id из plan или новый план", required = false) id: String?,
    ): String = call.text {
        val (planId, body) = decodePlan(plan.jsonText(), id?.let(::parseIdParam))
        val issues = source.planIssues(body.body, planId)
        if (issues.any { it.error }) throw ToolCallException("план не записан:\n" + issues.issuesText())
        val saved = write(planId, body)
        listOf("записан: " + saved.line(), issues.issuesText()).filter { it.isNotEmpty() }.joinToString("\n")
    }

    @Tool(
        name = "plan_rm", description = "Убрать план в корзину. Вернуть можно: plan_put с тем же id.",
        annotations = Annotations(title = "Убрать план", destructiveHint = true, idempotentHint = true, openWorldHint = false),
    )
    fun planRm(@ToolArg(description = "id плана") id: String): String = call.text {
        val plan = plans.get(id)
        plans.delete(id)
        "в корзине: " + plan.line()
    }

    /** Записать план; начатый или изменённый кем-то ещё — ошибка с объяснением. */
    private fun write(id: Uuid, body: PlanPut): Plan {
        val r = plans.put(id.toString(), TrainJson.encodeToString(PlanPut.serializer(), body))
        if (r.status != 409) return r.entity
        throw ToolCallException(
            r.entity.startedAt?.let { "план уже начат ($it) — меняется только новый план" }
                ?: "план изменился: сейчас версия ${r.entity.version} — возьми её через plan_get и повтори правку",
        )
    }

    private fun Plan.line() = "${date.weekday()} ${date.dm()} «${title ?: "без названия"}» ${status.name.lowercase()} v$version · id $id"

    // Гантели

    @Tool(
        name = "dumbbell_weights", description = "Какие веса гантелей собираются из набора владельца и из каких блинов.",
        annotations = Annotations(title = "Веса гантелей", readOnlyHint = true, destructiveHint = false, openWorldHint = false),
    )
    fun dumbbellWeights(): String = call.text { gear().weightsReport().text }

    @Tool(
        name = "dumbbell_setup", description = "Собрать гантели сразу; не собираются — ближайшие веса.",
        annotations = Annotations(title = "Собрать гантели", readOnlyHint = true, destructiveHint = false, openWorldHint = false),
    )
    fun dumbbellSetup(
        @ToolArg(description = "вес каждой гантели, кг: [12, 12] — пара, [16, 4] — разные", required = false) weights: List<Double>?,
        @ToolArg(description = "ещё груз без грифа (рюкзак), кг", required = false) load: Double?,
    ): String = call.text {
        val w = weights.orEmpty()
        if (w.isEmpty() && load == null) throw ToolCallException("нужны weights или load")
        if ((w + listOfNotNull(load)).any { it <= 0 }) throw ToolCallException("вес — больше нуля")
        gear().setupReport(w, load).text
    }

    @Tool(
        name = "dumbbell_plan", description = "Гантели по ходу плана: что собрать в начале и что переставлять перед подходами.",
        annotations = Annotations(title = "Гантели для плана", destructiveHint = false, idempotentHint = true, openWorldHint = false),
    )
    fun dumbbellPlan(
        @ToolArg(description = "id плана") id: String,
        @ToolArg(description = "записать шаги в body.equipment плана (прежние шаги заменятся)", defaultValue = "false") apply: Boolean,
    ): String = call.text {
        val plan = plans.get(id)
        val r = gear().planReport(plan.body, plan.body.blocks.flatMap { it.items }.map { it.exerciseId }.distinct().mapNotNull { source.exercise(it) }, profiles.get().coachRules)
        if (apply) write(plan.id, PlanPut(plan.date, plan.title, plan.body.copy(equipment = r.out.steps), baseVersion = plan.version))
        r.text + if (apply) "\nзаписано в план" else ""
    }

    private fun gear(): Gear = profiles.get().gear?.takeIf { it.present.isNotEmpty() }
        ?: throw ToolCallException("набор гантелей не задан — запиши его через gear_put")

    // Справочник

    @Tool(
        name = "exercise_list", description = "Справочник упражнений: id, название, тип записи, снаряд. В план идут только они.",
        annotations = Annotations(title = "Упражнения", readOnlyHint = true, destructiveHint = false, openWorldHint = false),
    )
    fun exerciseList(@ToolArg(description = "часть названия", required = false) q: String?): String = call.text {
        exercises.list(q).joinToString("\n") { e ->
            listOfNotNull(
                e.id.toString(), e.nameRu, e.recordType.name, e.equipment, "две гантели".takeIf { e.implements == 2 },
                "на каждую сторону".takeIf { e.perSide },
            ).joinToString(" · ")
        }.ifEmpty { "не нашлось — поищи в датасете: exercise_search" }
    }

    @Tool(
        name = "exercise_get", description = "Упражнение справочника целиком, JSON: мышцы, шаги техники, картинка.",
        annotations = Annotations(title = "Упражнение", readOnlyHint = true, destructiveHint = false, openWorldHint = false),
    )
    fun exerciseGet(@ToolArg(description = "id упражнения") id: String): String = call.json(Exercise.serializer()) { exercises.get(id) }

    @Tool(
        name = "exercise_search", description = "Поиск в датасете упражнений, которых нет в справочнике. Слова — английские.",
        annotations = Annotations(title = "Поиск в датасете", readOnlyHint = true, destructiveHint = false, openWorldHint = false),
    )
    fun exerciseSearch(
        @ToolArg(description = "английские слова: название, мышца, снаряд") q: String,
        @ToolArg(description = "сколько результатов, 1–100", defaultValue = "20") limit: Int,
    ): String = call.text {
        sourceExercises.search(q, limit.within("limit", 1..100)).joinToString("\n") { e ->
            listOfNotNull("sourceId ${e.id}", e.name, e.target, e.equipment).joinToString(" · ")
        }.ifEmpty { "не нашлось" }
    }

    @Tool(
        name = "exercise_add", description = "Добавить упражнение в справочник. Сначала проверь exercise_list: дубль делит историю надвое. Правила — guide, тема catalog.",
        annotations = Annotations(title = "Новое упражнение", destructiveHint = false, openWorldHint = false),
    )
    fun exerciseAdd(
        @ToolArg(
            description = "{nameRu, sourceId (из exercise_search: мышцы, снаряд, картинка), nameEn, recordType: WEIGHT_REPS|REPS|TIME|WEIGHT_TIME, " +
                "implements: 1|2, perSide, bodyweightFactor, equipment, musclesPrimary: [], musclesSecondary: []}; обязательно только nameRu",
        ) exercise: Map<String, Any?>,
    ): String = call.json(Exercise.serializer()) { exercises.create(decodeStrict(ExerciseCreate.serializer(), exercise.jsonText())) }

    @Tool(
        name = "exercise_edit", description = "Поправить своё упражнение: меняются только переданные поля. Общий справочник правит админ.",
        annotations = Annotations(title = "Поправить упражнение", destructiveHint = true, idempotentHint = true, openWorldHint = false),
    )
    fun exerciseEdit(
        @ToolArg(description = "id упражнения") id: String,
        @ToolArg(description = "поля как в exercise_add и instructions: [шаги техники]") exercise: Map<String, Any?>,
    ): String = call.json(Exercise.serializer()) { exercises.patch(id, decodeStrict(ExercisePatch.serializer(), exercise.jsonText())) }

    @Tool(
        name = "exercise_last", description = "Подходы последней тренировки с каждым упражнением, JSON — чтобы подобрать веса.",
        annotations = Annotations(title = "Последние подходы", readOnlyHint = true, destructiveHint = false, openWorldHint = false),
    )
    fun exerciseLast(
        @ToolArg(description = "id упражнений") ids: List<String>,
    ): String = call.json(ListSerializer(SetFact.serializer())) { exercises.lastSets(ids.joinToString(","), null) }

    // Журнал тренера

    @Tool(
        name = "journal_add",
        description = "Записать решение тренера: что решено, почему, когда пересмотреть. Коротко и ёмко: вся запись до 300 знаков, " +
            "только факты, цифры и условия, без рассуждений и пересказа плана. Пересмотр — новая запись с revises, старую не переписывай.",
        annotations = Annotations(title = "Записать решение", destructiveHint = false, openWorldHint = false),
    )
    fun journalAdd(
        @ToolArg(description = "что решено, одна-две фразы") decision: String,
        @ToolArg(description = "почему: цифры, оценки, слова владельца") reason: String,
        @ToolArg(description = "когда пересмотреть: условие по факту или дата") review: String,
        @ToolArg(description = "id решений, которые эта запись пересматривает", required = false) revises: List<String>?,
        @ToolArg(description = "id упражнений: запись попадёт в их историю", required = false) exercise: List<String>?,
        @ToolArg(description = "id разобранной тренировки", required = false) workout: String?,
        @ToolArg(description = "id плана, к которому решение", required = false) plan: String?,
        @ToolArg(description = "день решения, YYYY-MM-DD; по умолчанию сегодня", required = false) date: String?,
        @ToolArg(description = "id записи — исправить в ней опечатку", required = false) id: String?,
    ): String = call.text {
        val e = journal.put(
            (id?.let(::parseIdParam) ?: newId()).toString(),
            JournalPut(
                parseDate(date) ?: days.today(), decision, reason, review, workout?.let(::parseIdParam), plan?.let(::parseIdParam),
                exercise.orEmpty().map(::parseIdParam), revises.orEmpty().map(::parseIdParam),
            ),
        )
        source.journalText(listOf(e))
    }

    @Tool(
        name = "journal_list", description = "Журнал решений тренера, новые сначала.",
        annotations = Annotations(title = "Журнал", readOnlyHint = true, destructiveHint = false, openWorldHint = false),
    )
    fun journalList(
        @ToolArg(description = FROM, required = false) from: String?,
        @ToolArg(description = TO, required = false) to: String?,
        @ToolArg(description = "id упражнения", required = false) exercise: String?,
        @ToolArg(description = "только действующие, без пересмотренных", defaultValue = "false") active: Boolean,
        @ToolArg(description = "сколько записей", defaultValue = "30") limit: Int,
    ): String = call.text { source.journalText(journal.list(from, to, exercise, active, null, limit)).ifEmpty { "журнал пуст" } }

    // Замеры

    @Tool(
        name = "measure_add", description = "Записать замер: вес тела, складку, процент жира, обхват.",
        annotations = Annotations(title = "Записать замер", destructiveHint = false, openWorldHint = false),
    )
    fun measureAdd(
        @ToolArg(description = "weight — вес тела; fold_chest, fold_abdomen, fold_thigh — складки; bodyfat_photo — жир на глаз; waist и другие обхваты") type: String,
        @ToolArg(description = "число") value: Double,
        @ToolArg(description = "kg, mm, cm или %; пусто — kg для weight, mm для складок, % для жира, cm для остального", required = false) unit: String?,
        @ToolArg(description = "когда, полное время ISO 8601 с поясом; по умолчанию сейчас", required = false) at: String?,
        @ToolArg(description = "id тренировки, на которой сделан замер", required = false) workout: String?,
    ): String = call.json(Measurement.serializer()) {
        val moment = at?.let { runCatching { Instant.parse(it) }.getOrElse { _ -> throw ToolCallException("время не в формате ISO 8601: $at") } }
        val u = unit ?: when {
            type == BODYWEIGHT -> "kg"
            type.startsWith("fold_") -> "mm"
            type.startsWith("bodyfat") -> "%"
            else -> "cm"
        }
        val m = Measurement(newId(), type, value, u, moment ?: Clock.System.now(), workoutId = workout?.let(::parseIdParam))
        measurements.put(m.id.toString(), SyncPut(m, baseRev = 0, opId = newId())).entity
    }

    @Tool(
        name = "measure_list", description = "Замеры, новые сначала.",
        annotations = Annotations(title = "Замеры", readOnlyHint = true, destructiveHint = false, openWorldHint = false),
    )
    fun measureList(
        @ToolArg(description = "вид, например weight", required = false) type: String?,
        @ToolArg(description = FROM, required = false) from: String?,
        @ToolArg(description = TO, required = false) to: String?,
        @ToolArg(description = "id тренировки", required = false) workout: String?,
    ): String = call.text {
        measurements.list(type, from, to, workout).joinToString("\n") { "${it.measuredAt} ${it.type} ${it.value} ${it.unit}" }.ifEmpty { "замеров нет" }
    }

    // Фото

    @Tool(
        name = "photo_list", description = "Фото прогресса, новые сначала: когда снято, ракурс, заметка, id. Сами снимки — photo_get.",
        annotations = Annotations(title = "Фото прогресса", readOnlyHint = true, destructiveHint = false, openWorldHint = false),
    )
    fun photoList(
        @ToolArg(description = FROM, required = false) from: String?,
        @ToolArg(description = TO, required = false) to: String?,
        @ToolArg(description = "id тренировки", required = false) workout: String?,
    ): String = call.text { photos.list(from, to, workout).joinToString("\n") { it.line() }.ifEmpty { "фото нет" } }

    @Tool(
        name = "photo_get",
        description = "Посмотреть одно фото прогресса. Снимок личный и уходит модели: открывай, когда разбираешь изменения тела или владелец " +
            "попросил. Сравнивай один ракурс за разные даты.",
        annotations = Annotations(title = "Посмотреть фото", readOnlyHint = true, destructiveHint = false, openWorldHint = false),
    )
    fun photoGet(@ToolArg(description = "id фото") id: String): ToolResponse = call.response {
        val photo = photos.get(id)
        if (photo.contentType !in PHOTO_TYPES) throw ToolCallException("фото в формате ${photo.contentType} модели не показать — его видно в приложении")
        if (photo.size > PHOTO_MAX_BYTES) throw ToolCallException("файл фото слишком большой для модели (${photo.size / 1_000_000} МБ) — его видно в приложении")
        val bytes = (photos.file(id).entity as File).readBytes()
        ToolResponse.success(listOf(TextContent(photo.line()), ImageContent(Base64.getEncoder().encodeToString(bytes), photo.contentType)))
    }

    private fun Photo.line() = listOfNotNull(takenAt.toString(), pose, note?.let { "«$it»" }, workoutId?.let { "тренировка $it" }, "id $id").joinToString(" · ")

    // Профиль

    @Tool(
        name = "profile_get", description = "Профиль владельца, JSON: цели и ограничения (notes), снаряды, набор гантелей (gear), корзины, характер тренера (coach).",
        annotations = Annotations(title = "Профиль", readOnlyHint = true, destructiveHint = false, openWorldHint = false),
    )
    fun profileGet(): String = call.json(Profile.serializer()) { profiles.get() }

    @Tool(
        name = "profile_put",
        description = "Поправить профиль: меняются только переданные поля, внутри coach — тоже. Поле заменяется целиком: чтобы дополнить notes, " +
            "возьми их из profile_get и пришли полный новый текст. null — стереть поле.",
        annotations = Annotations(title = "Поправить профиль", destructiveHint = true, idempotentHint = true, openWorldHint = false),
    )
    fun profilePut(
        @ToolArg(
            description = "{name, equipment: текст, notes: текст, heightCm, birthDate: YYYY-MM-DD, baskets: [{name, exerciseIds: [], even}], " +
                "coach: {style, slowChanges, warmup, cooldown, weightStep}}",
        ) profile: Map<String, Any?>,
    ): String = call.json(Profile.serializer()) {
        val old = TrainJson.encodeToJsonElement(Profile.serializer(), profiles.get()).jsonObject
        val patch = TrainJson.parseToJsonElement(profile.jsonText()).jsonObject
        val coach = (patch["coach"] as? JsonObject)?.let { JsonObject((old["coach"] as? JsonObject).orEmpty() + it) }
        val merged = (old + patch + listOfNotNull(coach?.let { "coach" to it })).filterValues { it != JsonNull }
        profiles.put(decodeStrict(Profile.serializer(), JsonObject(merged).toString()))
    }

    @Tool(
        name = "gear_get", description = "Набор разборных гантелей, JSON: его можно поправить и отправить в gear_put. Что собирается — dumbbell_weights.",
        annotations = Annotations(title = "Набор гантелей", readOnlyHint = true, destructiveHint = false, openWorldHint = false),
    )
    fun gearGet(): String = call.json(Gear.serializer()) { gear() }

    @Tool(
        name = "gear_put", description = "Записать набор разборных гантелей целиком; остальной профиль не меняется.",
        annotations = Annotations(title = "Записать набор гантелей", destructiveHint = true, idempotentHint = true, openWorldHint = false),
    )
    fun gearPut(
        @ToolArg(
            description = "{handles: [{name, weight, sleeveMm, count, quick, lengthMm, material}], plates: [{label, weight, thicknessMm, count, material}], " +
                "loose: [{name, weight, count}]}; вес фактический, кг; sleeveMm — место под блины на одной стороне; quick — блины меняются за секунды",
        ) gear: Map<String, Any?>,
    ): String = call.text {
        profiles.put(profiles.get().copy(gear = decodeStrict(Gear.serializer(), gear.jsonText()))).gear?.toText().orEmpty()
    }

    private companion object {
        val FRONT_MATTER = Regex("\\A---\\n.*?\\n---\\n+", RegexOption.DOT_MATCHES_ALL)

        /** Skill написан для `gym` в терминале: чем отличается работа через инструменты. */
        const val GUIDE_INTRO = "> Текст написан для команд `gym`; здесь они заменены на инструменты: --опция команды — параметр с тем же именем. " +
            "Где сказано про файл JSON — передай объект прямо в параметре. Отправлять обратно нужно только то, что меняешь. " +
            "Файлы рядом (`body.md`, `catalog.md`) — темы guide: body, catalog. " +
            "Команда, для которой инструмента нет (загрузка и правка фото, корзина, картинки упражнений, `--json`), здесь недоступна: скажи об этом владельцу, не выдумывай.\n\n"
    }
}

/** Число в пределах, как у опции CLI. */
private fun Int.within(name: String, range: IntRange): Int =
    takeIf { it in range } ?: throw ToolCallException("$name — от ${range.first} до ${range.last}")

private fun Map<String, Any?>.jsonText(): String = VertxJson(this).encode()

/** Вызов инструмента: владелец ключа — в [CurrentUser], ошибки API — текстом для агента. */
@ApplicationScoped
class McpCall(private val identity: SecurityIdentity, private val user: CurrentUser, private val manager: ToolManager) {
    private val log = Logger.getLogger("train.mcp")

    /** Команды `gym` в текстах → имена инструментов; длинные раньше коротких. */
    private val commands: List<Pair<Regex, String>> by lazy {
        manager.map { it.name() }.sortedByDescending { it.length }.map { name ->
            // «plan put» понятно и без gym, а «history» или «weeks» — обычные слова
            val prefix = if ('_' in name) "(?:gym )?" else "gym "
            Regex("(?<![\\w-])$prefix${name.replace('_', ' ')}(?![\\w-])") to name
        }
    }

    /** Ответ текстом для чтения: подсказки в нём называют инструменты. */
    fun text(block: suspend () -> String): String = inTools(run(block))

    /** Ответ данными: как есть — агент может отправить их обратно. */
    fun <T> json(serializer: SerializationStrategy<T>, block: suspend () -> T): String = TrainJson.encodeToString(serializer, run(block))

    /** Ответ не только текстом: картинка. */
    fun response(block: suspend () -> ToolResponse): ToolResponse = run(block)

    private fun inTools(text: String) = commands.fold(text) { t, (command, tool) -> t.replace(command, tool) }

    private fun <T> run(block: suspend () -> T): T {
        val (me, keyId) = identity.getAttribute<Pair<Me, Uuid>>(MCP_CALLER) ?: throw ToolCallException("нет ключа")
        user.me = me
        user.keyId = keyId
        try {
            return runBlocking { block() }
        } catch (e: ToolCallException) {
            throw ToolCallException(inTools(e.message.orEmpty()))
        } catch (e: WebApplicationException) {
            throw ToolCallException((e.response.entity as? ApiError)?.error ?: "ошибка ${e.response.status}")
        } catch (e: IllegalArgumentException) {
            // Разбор присланного JSON: текст называет поле
            throw ToolCallException(e.message ?: "некорректный запрос")
        } catch (e: Exception) {
            // Сообщение может содержать личные данные — в лог только место
            log.errorf("event=unhandled type=%s location=%s", e.javaClass.name, e.stackTrace.firstOrNull())
            throw ToolCallException("внутренняя ошибка сервера")
        }
    }
}
