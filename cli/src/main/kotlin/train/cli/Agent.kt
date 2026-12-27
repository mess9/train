package train.cli

import com.github.ajalt.clikt.core.Context
import com.github.ajalt.clikt.parameters.arguments.argument
import com.github.ajalt.clikt.parameters.arguments.multiple
import com.github.ajalt.clikt.parameters.options.default
import com.github.ajalt.clikt.parameters.options.flag
import com.github.ajalt.clikt.parameters.options.multiple
import com.github.ajalt.clikt.parameters.options.option
import com.github.ajalt.clikt.parameters.options.required
import com.github.ajalt.clikt.parameters.types.int
import com.github.ajalt.clikt.parameters.types.restrictTo
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.todayIn
import train.client.ApiClient
import train.core.AGENT_TEXT_LEGEND
import train.core.BODYWEIGHT
import train.core.BlockRole
import train.core.COACH_ONBOARDING
import train.core.Comparison
import train.core.HealthExclusionCreate
import train.core.JournalEntry
import train.core.JournalPut
import train.core.PlanStatus
import train.core.Workout
import train.core.coachRules
import train.core.dm
import train.core.dmy
import train.core.needsOnboarding
import train.core.newId
import train.core.programText
import train.core.rulesText
import train.core.toShortText
import train.core.toText
import train.core.weekday
import kotlin.time.Clock
import kotlin.uuid.Uuid

// Чтение для агента — текстом из core (ADR 0014): факты плотно, без ключей JSON. --json — как раньше

private fun today() = Clock.System.todayIn(TimeZone.currentSystemDefault())

/** Команда с текстовым выводом для агента и `--json` для скриптов. */
abstract class TextCommand(name: String, about: String) : ApiCommand(name, about) {
    protected val json by option("--json", help = "JSON вместо текста").flag()
}

/** Названия упражнений по id: то, чего нет в самом ответе (замены, журнал). */
private suspend fun names(api: ApiClient, ids: Collection<Uuid>): Map<Uuid, String> =
    ids.toSet().mapNotNull { id -> runCatching { id to api.exercise(id).nameRu }.getOrNull() }.toMap()

private suspend fun compareText(api: ApiClient, c: Comparison, planNotes: Boolean): String {
    val items = c.blocks.flatMap { it.items }
    val names = names(api, items.mapNotNull { it.replacedFrom })
    return c.toText({ names[it] }, planNotes)
}

class CompareCmd : TextCommand("compare", "План против факта по тренировке: подходы, итоги, прошлые результаты") {
    private val id by argument("workoutId").uuid()
    private val notes by option("--notes", help = "с заметками плана к упражнениям").flag()

    override fun help(context: Context) = super.help(context) + "\n\n" + AGENT_TEXT_LEGEND

    override suspend fun exec() {
        val c = api.compare(id)
        if (json) out(c) else echo(compareText(api, c, notes))
    }
}

class HistoryCmd : TextCommand(
    "history",
    "История упражнений: последние тренировки целиком, ранние — лучшая за месяц, рекорд, плато, решения журнала. " +
        "Без id — упражнения основных блоков за месяц",
) {
    private val ids by argument("exerciseId").uuid().multiple()
    private val recent by option("--recent", help = "сколько последних тренировок целиком, по умолчанию 8").int().restrictTo(1, 100)
    private val since by option("--since", help = "вместо --recent: все тренировки с этого дня целиком").date()

    override fun help(context: Context) = super.help(context) + "\n\n" + AGENT_TEXT_LEGEND

    override suspend fun exec() {
        val h = api.history(ids, recent, since)
        if (json) out(h) else echo(h.toText().ifEmpty { "нет истории" })
    }
}

class WeeksCmd : TextCommand("weeks", "Недели с понедельника: тренировки, минуты, оценки, объём, вес, группы мышц. По умолчанию восемь") {
    private val from by option("--from", help = "день первой недели").date()
    private val to by option("--to", help = "день последней недели").date()

    override suspend fun exec() {
        val w = api.weeks(from, to)
        if (json) out(w) else echo(w.toText())
    }
}


// Сон, пульс, шаги с телефона (ADR 0015)

class HealthDays : TextCommand(
    "days",
    "Сон, пульс ночью, SpO2, шаги по дням: итог последней недели против остальных дней, дни новые сначала. " +
        "Ночь дня — сон, закончившийся этим утром",
) {
    private val from by option("--from").date()
    private val to by option("--to", help = "по умолчанию сегодня").date()
    private val days by option("--days", help = "сколько дней, если нет --from; по умолчанию 14").int().restrictTo(1, 366).default(14)

    override suspend fun exec() {
        val end = to ?: today()
        val r = api.health(from ?: end.minus(DatePeriod(days = days - 1)), end)
        if (json) out(r) else echo(r.toText())
    }
}

class HealthExclude : TextCommand(
    "exclude",
    "Исключить дни: данные не владельца (браслет носил другой). Сохранённые записи удаляются, новые не принимаются",
) {
    private val from by option("--from").date().required()
    private val to by option("--to").date().required()
    private val source by option("--source", help = "только этот источник, например com.xiaomi.wearable; по умолчанию все")
    private val note by option("--note", help = "почему")

    override suspend fun exec() {
        val r = api.excludeHealth(HealthExclusionCreate(from, to, source, note))
        if (json) out(r) else echo("исключено ${r.exclusion.from.dmy()}–${r.exclusion.to.dmy()}, удалено записей: ${r.removed} · id ${r.exclusion.id}")
    }
}

class HealthExclusions : TextCommand("exclusions", "Исключённые дни") {
    override suspend fun exec() {
        val list = api.healthExclusions()
        if (json) out(list) else echo(
            list.joinToString("\n") { e ->
                "${e.from.dmy()}–${e.to.dmy()} ${e.source ?: "все источники"}${e.note?.let { ": $it" } ?: ""} · id ${e.id}"
            }.ifEmpty { "исключений нет" },
        )
    }
}

class HealthUnexclude : ApiCommand("unexclude", "Снять исключение; удалённые записи вернёт только повторная отправка с телефона") {
    private val id by argument("id").uuid()
    override suspend fun exec() {
        api.deleteHealthExclusion(id)
    }
}

// Журнал тренера

class JournalAdd : TextCommand(
    "add",
    "Записать решение: что решено, почему и когда пересмотреть — все три обязательны. Решение не переписывают: " +
        "пересмотр — новая запись с --revises (можно несколько: одна запись закрывает все отработавшие); --id — только исправить опечатку",
) {
    private val decision by option("--decision", help = "что решено").required()
    private val reason by option("--reason", help = "почему: цифры, оценки, слова владельца, правило профиля").required()
    private val review by option("--review", help = "когда пересмотреть: условие по факту или дата").required()
    private val revises by option("--revises", help = "id решения, которое эта запись пересматривает; можно несколько").uuid().multiple()
    private val date by option("--date", help = "день решения, по умолчанию сегодня").date()
    private val workout by option("--workout", help = "разобранная тренировка").uuid()
    private val plan by option("--plan", help = "план, к которому решение").uuid()
    private val exercises by option("--exercise", help = "упражнение; можно несколько — запись попадёт в их историю").uuid().multiple()
    private val id by option("--id", help = "id записи — исправить опечатку; по умолчанию новый").uuid()

    override suspend fun exec() {
        val e = api.putJournal(id ?: newId(), JournalPut(date ?: today(), decision, reason, review, workout, plan, exercises, revises))
        if (json) out(e) else names(api, e.exerciseIds).let { names -> echo(listOf(e).toText { names[it] }) }
    }
}

class JournalList : TextCommand("list", "Журнал тренера, новые сначала") {
    private val from by option("--from").date()
    private val to by option("--to").date()
    private val exercise by option("--exercise", help = "только про это упражнение").uuid()
    private val active by option("--active", help = "только действующие решения, без пересмотренных").flag()
    private val deleted by option("--deleted", help = "только из корзины").flag()
    private val limit by option("--limit").int().default(30)

    override suspend fun exec() {
        val list = api.journal(from, to, exercise, limit, active, deleted)
        if (json) out(list) else {
            val names = names(api, list.flatMap { it.exerciseIds })
            echo(list.toText { names[it] }.ifEmpty { "журнал пуст" })
        }
    }
}

class JournalRm : ApiCommand("rm", "Запись журнала — в корзину. Пересмотреть решение — journal add --revises") {
    private val id by argument("id").uuid()
    override suspend fun exec() {
        api.deleteJournal(id)
    }
}

class JournalRestore : TextCommand("restore", "Вернуть запись журнала из корзины") {
    private val id by argument("id").uuid()
    override suspend fun exec() {
        val e = api.restoreJournal(id)
        if (json) out(e) else names(api, e.exerciseIds).let { names -> echo(listOf(e).toText { names[it] }) }
    }
}

/** Сон в `brief`: итог за столько дней, построчно — последние [BRIEF_HEALTH_LINES]. */
private const val BRIEF_HEALTH_DAYS = 28
private const val BRIEF_HEALTH_LINES = 10

/** Сколько неразобранных тренировок, кроме последней, `brief` показывает целиком. */
private const val BRIEF_UNREVIEWED = 2

/**
 * Всё для плана и разбора за один вызов, окно — [days] дней (по умолчанию месяц): профиль, планы,
 * журнал (действующие решения любой давности целиком, пересмотренные за окно — строкой), программа
 * сейчас (по строке на упражнение: последний факт, план, действующее решение), недели, сон за 4
 * недели, последняя тренировка и неразобранные — те, на которые нет записи журнала, — и история
 * упражнений программы.
 */
class BriefCmd : ApiCommand("brief", "Сводка для агента перед планом или разбором: профиль, планы, журнал, программа сейчас, недели, сон, тренировки, история") {
    private val days by option("--days", help = "окно журнала, тренировок и истории, по умолчанию 30").int().restrictTo(1, 365).default(30)
    private val weeks by option("--weeks", help = "сколько недель, по умолчанию 8").int().restrictTo(1, 104).default(8)

    override fun help(context: Context) = super.help(context) + "\n\n" + AGENT_TEXT_LEGEND

    override suspend fun exec() {
        val today = today()
        val since = today.minus(DatePeriod(days = days - 1))
        val profile = api.profile()
        val weight = api.measurements(BODYWEIGHT).maxByOrNull { it.measuredAt }
        val plans = api.plans(from = today.minus(DatePeriod(days = 7)))
        val entries = (api.journal(active = true) + api.journal(from = since))
            .distinctBy { it.id }.sortedWith(compareByDescending<JournalEntry> { it.date }.thenByDescending { it.createdAt })
        val ws = api.weeks(today.minus(DatePeriod(days = 7 * (weeks - 1))), today)
        val workouts = api.workouts(from = since).filter { !it.deleted && it.finishedAt != null }.sortedByDescending { it.startedAt }
        val reviewed = entries.mapNotNull { it.workoutId }.toSet()
        val unreviewed = workouts.drop(1).filter { it.id !in reviewed }
        val history = api.history(since = since)
        // Названия из истории уже есть: запрашиваем только упражнения журнала, шагов оборудования, новые в планах и корзинах
        val planned = plans.filter { it.status != PlanStatus.STARTED }
            .flatMap { p -> p.body.blocks.filter { it.role == BlockRole.MAIN }.flatMap { b -> b.items.map { it.exerciseId } } }
        val known = history.associate { it.exerciseId to it.name }
        val names = known + names(api, entries.flatMap { it.exerciseIds } + plans.flatMap { p -> p.body.equipment.mapNotNull { it.exerciseId } } +
            (planned + profile.baskets.orEmpty().flatMap { it.exerciseIds } - known.keys))
        // Сервер без /health (ещё не обновлён) — раздел пустой, brief работает
        val health = runCatching { api.health(today.minus(DatePeriod(days = BRIEF_HEALTH_DAYS - 1)), today) }.getOrNull()

        suspend fun workout(w: Workout): String {
            val mark = if (w.id in reviewed) "" else " · не разобрана"
            return "### ${(w.date?.dmy() ?: "")}$mark\n" + compareText(api, api.compare(w.id), planNotes = false)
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
                    live.toText { names[it] }.ifEmpty { null },
                    revised.takeIf { it.isNotEmpty() }?.let {
                        "### пересмотренные за $days дн. — кратко; целиком: gym journal list --from ${since}\n" + it.toShortText { id -> names[id] }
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
        echo(sections.joinToString("\n\n") { (title, body) -> "$title\n${body.ifEmpty { "—" }}" })
    }
}
