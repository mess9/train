package train.core

import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlin.uuid.Uuid

// Тексты для агента, которым нужно несколько запросов (ADR 0014, 0020): CLI берёт данные по HTTP,
// MCP на сервере — из базы, а собирает их один код

/** Откуда брать данные для агента. Подсказки в текстах — командами `gym`; MCP меняет их на свои инструменты. */
interface AgentSource {
    suspend fun profile(): Profile

    /** `null` — в справочнике нет. */
    suspend fun exercise(id: Uuid): Exercise?
    suspend fun bodyweights(): List<Measurement>
    suspend fun plans(from: LocalDate): List<Plan>
    suspend fun journal(from: LocalDate? = null, active: Boolean = false): List<JournalEntry>
    suspend fun weeks(from: LocalDate, to: LocalDate): List<WeekSummary>
    suspend fun workouts(from: LocalDate): List<Workout>
    suspend fun history(since: LocalDate): List<ExerciseHistory>
    suspend fun compare(workoutId: Uuid): Comparison
    suspend fun health(from: LocalDate, to: LocalDate): HealthReport
}

/** Названия упражнений по id: то, чего нет в самом ответе (замены, журнал). Не нашлось — нет в ответе. */
suspend fun AgentSource.names(ids: Collection<Uuid>): Map<Uuid, String> =
    ids.toSet().mapNotNull { id -> runCatching { exercise(id) }.getOrNull()?.let { id to it.nameRu } }.toMap()

/** План против факта текстом, с названиями заменённых упражнений. */
suspend fun AgentSource.compareText(c: Comparison, planNotes: Boolean): String {
    val names = names(c.blocks.flatMap { it.items }.mapNotNull { it.replacedFrom })
    return c.toText({ names[it] }, planNotes)
}

/** Журнал текстом, с названиями упражнений. */
suspend fun AgentSource.journalText(entries: List<JournalEntry>): String {
    val names = names(entries.flatMap { it.exerciseIds })
    return entries.toText { names[it] }
}

/** Состав плана против справочника и профиля; `<id>` в подсказках — ID этого плана. */
suspend fun AgentSource.planIssues(body: PlanBody, planId: Uuid): List<PlanIssue> {
    val ids = body.blocks.flatMap { b -> b.items.map { it.exerciseId } }.toSet()
    val exercises = ids.mapNotNull { exercise(it) }.associateBy { it.id }
    return checkPlan(body, exercises, profile()).map { it.copy(text = it.text.replace("<id>", planId.toString())) }
}

/** Сон в `brief`: итог за столько дней, построчно — последние [BRIEF_HEALTH_LINES]. */
private const val BRIEF_HEALTH_DAYS = 28
private const val BRIEF_HEALTH_LINES = 10

/** Сколько неразобранных тренировок, кроме последней, `brief` показывает целиком. */
private const val BRIEF_UNREVIEWED = 2

/** Пересмотренные решения в `brief` — за столько дней, раньше — только число: за месяц их набирается с четверть сводки. */
private const val BRIEF_REVISED_DAYS = 7

/**
 * Всё для плана и разбора за один вызов, окно — [days] дней (по умолчанию месяц): профиль, планы,
 * журнал (действующие решения любой давности целиком, пересмотренные за неделю — строкой, раньше — числом), программа
 * сейчас (по строке на упражнение: последний факт, план, действующее решение), недели, сон за 4
 * недели, последняя тренировка и неразобранные — те, на которые нет записи журнала, — и история
 * упражнений программы.
 */
suspend fun AgentSource.briefText(today: LocalDate, days: Int = 30, weeks: Int = 8): String {
    val since = today.minus(DatePeriod(days = days - 1))
    val profile = profile()
    val weight = bodyweights().maxByOrNull { it.measuredAt }
    val plans = plans(from = today.minus(DatePeriod(days = 7)))
    val entries = (journal(active = true) + journal(from = since))
        .distinctBy { it.id }.sortedWith(compareByDescending<JournalEntry> { it.date }.thenByDescending { it.createdAt })
    val revisedSince = maxOf(since, today.minus(DatePeriod(days = BRIEF_REVISED_DAYS - 1)))
    val ws = weeks(today.minus(DatePeriod(days = 7 * (weeks - 1))), today)
    val workouts = workouts(from = since).filter { !it.deleted && it.finishedAt != null }.sortedByDescending { it.startedAt }
    val reviewed = entries.mapNotNull { it.workoutId }.toSet()
    val unreviewed = workouts.drop(1).filter { it.id !in reviewed }
    val history = history(since = since)
    // Названия из истории уже есть: запрашиваем только упражнения журнала, шагов оборудования, новые в планах и корзинах
    val planned = plans.filter { it.status != PlanStatus.STARTED }
        .flatMap { p -> p.body.blocks.filter { it.role == BlockRole.MAIN }.flatMap { b -> b.items.map { it.exerciseId } } }
    val known = history.associate { it.exerciseId to it.name }
    val names = known + names(entries.flatMap { it.exerciseIds } + plans.flatMap { p -> p.body.equipment.mapNotNull { it.exerciseId } } +
        (planned + profile.baskets.orEmpty().flatMap { it.exerciseIds } - known.keys))
    // Сервер без /health (ещё не обновлён) — раздел пустой, brief работает
    val health = runCatching { health(today.minus(DatePeriod(days = BRIEF_HEALTH_DAYS - 1)), today) }.getOrNull()

    suspend fun workout(w: Workout): String {
        val mark = if (w.id in reviewed) "" else " · не разобрана"
        return "### ${(w.date?.dmy() ?: "")}$mark\n" + compareText(compare(w.id), planNotes = false)
    }

    // Под заголовком — строка «> …»: что в разделе и как его читать, чтобы skill не пересказывал вывод
    val sections = listOf(
        "## легенда" to AGENT_TEXT_LEGEND,
        "## профиль\n> правила и ответы владельца — главнее привычек тренера; правка — profile get → profile put" to listOfNotNull(
            COACH_ONBOARDING.takeIf { profile.needsOnboarding },
            profile.coach?.style?.takeIf { it.isNotBlank() }?.let { "характер тренера (coach.style):\n$it" },
            "правила плана (coach, проверяет plan check): " + profile.coachRules.rulesText(),
            profile.heightCm?.let { "рост ${it.toInt()} см" },
            weight?.let { "вес тела ${it.value} кг" }
                ?: "вес тела неизвестен, в объёме он ноль — спроси владельца, хотя бы примерный, и запиши: gym measure add weight <кг>",
            profile.equipment?.let { "оборудование: $it" },
            profile.gear?.takeIf { it.handles.isNotEmpty() }?.let { "гантели (фактический вес, `gym dumbbell …`):\n${it.toText()}" },
            profile.baskets?.takeIf { it.isNotEmpty() }?.let { bs ->
                "корзины (их считает plan check):\n" + bs.joinToString("\n") { b ->
                    "${b.name}${if (b.even) "" else " (вне счёта)"}: " + b.exerciseIds.joinToString(", ") { names[it] ?: it.toString() }
                }
            },
            profile.notes?.let { "заметки:\n$it" },
        ).joinToString("\n"),
        "## планы с недели назад\n> overdue — не начат в срок: перенести (plan put --id) или убрать (plan rm); строки под планом — шаги оборудования" to plans.sortedBy { it.date }.joinToString("\n") {
            "${it.date.weekday()} ${it.date.dm()} «${it.title ?: "без названия"}» ${it.status.name.lowercase()} v${it.version} · id ${it.id}" +
                it.body.equipment.joinToString("") { step -> "\n  ${step.label { id -> names[id] }} → ${step.setup}" }
        },
        // Пересмотренные — строкой: история «решил → поменял» видна, а текст не дублирует действующие
        "## журнал: действующие решения и записи за $days дн.\n> действующие — продолжай, не выводи заново; пересмотр — journal add --revises <id> (можно несколько)" to entries.partition { it.revisedBy == null }.let { (live, revised) ->
            listOfNotNull(
                live.toText(revisedIds = false) { names[it] }.ifEmpty { null },
                revised.takeIf { it.isNotEmpty() }?.let {
                    val (fresh, older) = it.partition { e -> e.date >= revisedSince }
                    val more = if (older.isEmpty()) "" else "раньше — ещё ${older.size}, загляни, прежде чем вернуть старую идею; "
                    "### пересмотренные с ${revisedSince.dm()} — кратко; ${more}целиком: gym journal list --from $since\n" +
                        fresh.toShortText { id -> names[id] }.ifEmpty { "—" }
                },
            ).joinToString("\n\n")
        },
        // Состояние программы одним взглядом; подробности — в журнале выше и в истории ниже
        "## программа сейчас — последний факт | план | действующее решение\n" +
            "> ♥/👎 — последняя отметка владельца с днём; плато N — тренировок после рекорда; ближайший не начатый план, " +
            "«нет в планах» — выпало; «решения нет» — не записано; после · — готовые --revises для закрытия" to programText(history, plans, entries) { names[it] },
        "## недели с понедельника\n> рабочие подходы и оценки, сверх плана и пропущенные, объём, вес, части тела" to ws.toText(),
        "## сон и восстановление за $BRIEF_HEALTH_DAYS дн.\n> ночь дня — сон, закончившийся этим утром; фазы — только тренд нынешнего браслета; " +
            "пульса покоя и HRV может не быть; дольше — gym health days --days 60" to (health?.toText(lines = BRIEF_HEALTH_LINES) ?: "сервер не отдал данные сна"),
        "## тренировки: последняя и неразобранные\n> не разобрана — нет записи журнала с её --workout; шапка — день, длительность, вес, итоги, замеры, " +
            "комментарий владельца; блок — минуты и темп прохода; строка — факт, цель, было" to buildList {
            workouts.firstOrNull()?.let { add(workout(it)) }
            unreviewed.take(BRIEF_UNREVIEWED).forEach { add(workout(it)) }
            unreviewed.drop(BRIEF_UNREVIEWED).takeIf { it.isNotEmpty() }?.let { rest ->
                add("ещё не разобраны: " + rest.joinToString(", ") { "${it.date?.dmy()} ${it.id}" })
            }
        }.joinToString("\n\n"),
        // Журнал — уже выше целиком: в истории не повторять
        "## история упражнений программы за $days дн.\n> тренировки окна целиком, раньше — лучшая за месяц; старше окна — gym history <id> --since <день>, " +
            "журнал — gym journal list --from <день>" to history.map { it.copy(journal = emptyList()) }.toText(),
    )
    return sections.joinToString("\n\n") { (title, body) -> "$title\n${body.ifEmpty { "—" }}" }
}
