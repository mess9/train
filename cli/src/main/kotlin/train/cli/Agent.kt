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
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.todayIn
import train.client.ApiClient
import train.client.ApiException
import train.core.AGENT_TEXT_LEGEND
import train.core.AgentSource
import train.core.BODYWEIGHT
import train.core.briefText
import train.core.compareText
import train.core.journalText
import train.core.HealthExclusionCreate
import train.core.JournalPut
import train.core.dmy
import train.core.newId
import train.core.toText
import kotlin.time.Clock
import kotlin.uuid.Uuid

// Чтение для агента — текстом из core (ADR 0014): факты плотно, без ключей JSON. --json — как раньше

private fun today() = Clock.System.todayIn(TimeZone.currentSystemDefault())

/** Команда с текстовым выводом для агента и `--json` для скриптов. */
abstract class TextCommand(name: String, about: String) : ApiCommand(name, about) {
    protected val json by option("--json", help = "JSON вместо текста").flag()
}

/** Данные для текстов агента — с сервера. */
internal fun ApiClient.source(): AgentSource = ApiSource(this)

private class ApiSource(private val api: ApiClient) : AgentSource {
    override suspend fun profile() = api.profile()
    override suspend fun exercise(id: Uuid) = try {
        api.exercise(id)
    } catch (e: ApiException) {
        if (e.status == 404) null else throw e
    }
    override suspend fun bodyweights() = api.measurements(BODYWEIGHT)
    override suspend fun plans(from: LocalDate) = api.plans(from)
    override suspend fun journal(from: LocalDate?, active: Boolean) = api.journal(from = from, active = active)
    override suspend fun weeks(from: LocalDate, to: LocalDate) = api.weeks(from, to)
    override suspend fun workouts(from: LocalDate) = api.workouts(from)
    override suspend fun history(since: LocalDate) = api.history(since = since)
    override suspend fun compare(workoutId: Uuid) = api.compare(workoutId)
    override suspend fun health(from: LocalDate, to: LocalDate) = api.health(from, to)
}

class CompareCmd : TextCommand("compare", "План против факта по тренировке: подходы, итоги, прошлые результаты") {
    private val id by argument("workoutId").uuid()
    private val notes by option("--notes", help = "с заметками плана к упражнениям").flag()

    override fun help(context: Context) = super.help(context) + "\n\n" + AGENT_TEXT_LEGEND

    override suspend fun exec() {
        val c = api.compare(id)
        if (json) out(c) else echo(api.source().compareText(c, notes))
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
    "Записать решение: что решено, почему и когда пересмотреть — все три обязательны, вместе до 300 знаков. Решение не переписывают: " +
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
        if (json) out(e) else echo(api.source().journalText(listOf(e)))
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
        if (json) out(list) else echo(api.source().journalText(list).ifEmpty { "журнал пуст" })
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
        if (json) out(e) else echo(api.source().journalText(listOf(e)))
    }
}

class BriefCmd : ApiCommand("brief", "Сводка для агента перед планом или разбором: профиль, планы, журнал, программа сейчас, недели, сон, тренировки, история") {
    private val days by option("--days", help = "окно журнала, тренировок и истории, по умолчанию 30").int().restrictTo(1, 365).default(30)
    private val weeks by option("--weeks", help = "сколько недель, по умолчанию 8").int().restrictTo(1, 104).default(8)

    override fun help(context: Context) = super.help(context) + "\n\n" + AGENT_TEXT_LEGEND

    override suspend fun exec() = echo(api.source().briefText(today(), days, weeks))
}
