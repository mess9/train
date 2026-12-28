package train.core

import kotlinx.datetime.LocalDate
import kotlinx.datetime.number
import kotlin.math.round
import kotlin.time.Instant
import kotlin.uuid.Uuid

// Текст для агента (ADR 0014): факты плотно, без повторяющихся ключей JSON. Легенда — AGENT_TEXT_LEGEND

/** Легенда текстового вывода: в `--help` команд и в скилле. */
const val AGENT_TEXT_LEGEND = """Оценки: ↑ легко, ✓ норма, ✕ тяжело, без значка — не оценено. — пропущен, + сверх плана.
Подходы с одной нагрузкой — группой: «12кг: 10✓ 10✕ · 14кг: 8✓»; вес — одного снаряда, +5кг — доп. вес.
Цель: «3× 12кг 8–10 r3» — три подхода, 8–10 повторов, запас 3. Σ — сумма повторов или секунд.
Тренд лучшего подхода к прошлой тренировке: ▲ рост, = так же, ▼ спад.
Отметки владельца у упражнения: ♥ очень понравилось, 👎 не понравилось.
Пульс по браслету: у тренировки — средний и максимальный, у блока — «пульс 128/156» (ср/макс; от конца
прошлого блока до последнего подхода — сравнивай один и тот же блок между тренировками).
«рекорд» у подхода — лучший подход выше прошлой оценки силы больше чем на 0,5 % (первое выполнение — не
рекорд); «рекорд объёма» — тоннаж выше всех прошлых тренировок. «владелец:» — его заметка к упражнению;
«(замена: вместо …)», «до замены» — подходы старого упражнения. «было» — прошлая тренировка с упражнением."""

internal fun num(d: Double): String {
    val r = round(d * 100) / 100
    val l = r.toLong()
    return if (r == l.toDouble()) l.toString() else r.toString()
}

private fun pad(n: Int) = n.toString().padStart(2, '0')

/** `11.11` */
fun LocalDate.dm(): String = "${pad(day)}.${pad(month.number)}"

/** `11.11.2026` */
fun LocalDate.dmy(): String = "${dm()}.$year"

private val WEEKDAYS = listOf("пн", "вт", "ср", "чт", "пт", "сб", "вс")

fun LocalDate.weekday(): String = WEEKDAYS[dayOfWeek.ordinal]

fun Rating?.mark(): String = when (this) {
    Rating.EASY -> "↑"
    Rating.NORMAL -> "✓"
    Rating.HARD -> "✕"
    null -> ""
}

private fun Trend?.mark(): String = when (this) {
    Trend.UP -> " ▲"
    Trend.SAME -> " ="
    Trend.DOWN -> " ▼"
    null -> ""
}

private fun quote(s: String) = "«${s.trim().replace(Regex("\\s*\\n\\s*"), " / ")}»"

private fun DoneSet.load(): String? = when (recordType) {
    RecordType.WEIGHT_REPS, RecordType.WEIGHT_TIME -> weight?.let { "${num(it)}кг" }
    RecordType.REPS -> extraWeight?.takeIf { it > 0 }?.let { "+${num(it)}кг" }
    RecordType.TIME -> null
}

private fun DoneSet.value(): String = when (recordType) {
    RecordType.TIME, RecordType.WEIGHT_TIME -> seconds?.let { "${it}с" } ?: "?"
    RecordType.REPS, RecordType.WEIGHT_REPS -> reps?.toString() ?: "?"
}

/** Подход одним токеном с нагрузкой: `+5кг 8✓`. */
fun DoneSet.text(): String = listOfNotNull(load(), value() + rating.mark()).joinToString(" ")

/** Токен подхода: нагрузка группирует подходы; пропущенный без нагрузки цели встаёт в текущую группу. */
private class Token(val load: String?, val text: String, val skipped: Boolean = false)

private fun DoneSet.token(prefix: String = "", record: Boolean = false) =
    Token(load(), prefix + value() + rating.mark() + (if (record) " рекорд" else "") + (note?.takeIf { it.isNotBlank() }?.let { " " + quote(it) } ?: ""))

private fun tokens(ts: List<Token>): String {
    val groups = mutableListOf<Pair<String?, MutableList<String>>>()
    for (t in ts) {
        val last = groups.lastOrNull()
        if (last != null && (last.first == t.load || t.skipped && t.load == null)) last.second += t.text
        else groups += t.load to mutableListOf(t.text)
    }
    return groups.joinToString(" · ") { (load, items) -> (load?.let { "$it: " } ?: "") + items.joinToString(" ") }
}

/** Подходы подряд с одной нагрузкой — одной группой: `12кг: 10✕ 10✓ · 14кг: 8✓`. */
fun renderSets(sets: List<DoneSet>): String = tokens(sets.map { it.token() })

private fun TargetSet.load(): String? = weight?.let { "${num(it)}кг" } ?: extraWeight?.takeIf { it > 0 }?.let { "+${num(it)}кг" }

private fun TargetSet.text(): String {
    val load = load()
    val amount = seconds?.let { "${it}с" } ?: when {
        repsMin != null && repsMax != null && repsMin != repsMax -> "$repsMin–$repsMax"
        else -> (repsMin ?: repsMax)?.toString()
    }
    return listOfNotNull(load, amount, rir?.let { "r$it" }).joinToString(" ").ifEmpty { "свободно" }
}

/** Цели подряд одинаковые — с множителем: `3× 12кг 8–10 r3`, разные — через запятую. */
fun renderTargets(targets: List<TargetSet>): String {
    val runs = mutableListOf<Pair<String, Int>>()
    for (t in targets.map { it.text() }) {
        if (runs.lastOrNull()?.first == t) runs[runs.lastIndex] = t to runs.last().second + 1 else runs += t to 1
    }
    return runs.joinToString(", ") { (t, n) -> if (n > 1) "$n× $t" else t }
}

private fun total(sets: List<DoneSet>): String? {
    if (sets.size < 2) return null
    val secs = sets.mapNotNull { it.seconds }
    val reps = sets.mapNotNull { it.reps }
    return when {
        sets.first().recordType.usesSeconds && secs.isNotEmpty() -> "Σ${secs.sum()}с"
        reps.isNotEmpty() -> "Σ${reps.sum()}"
        else -> null
    }
}

private fun minutes(from: Instant, to: Instant) = (to - from).inWholeMinutes

private val ROLE = mapOf(BlockRole.WARMUP to "разминка", BlockRole.MAIN to "основной", BlockRole.COOLDOWN to "заминка")

/**
 * Тренировка для агента: шапка (день, длительность, вес, итоги, замеры, комментарий), блоки с
 * минутами и темпом прохода, по строке на упражнение — факт, цель, прошлый результат, отметки
 * владельца. [names] — названия для замен; [planNotes] — добавить заметки плана.
 */
fun Comparison.toText(names: (Uuid) -> String? = { null }, planNotes: Boolean = false): String = buildString {
    val day = date
    val head = listOfNotNull(
        day?.let { "${it.weekday()} ${it.dmy()}" } ?: startedAt.toString(),
        totals.durationSec?.let { "${it / 60} мин" } ?: "не завершена",
        bodyweightKg?.let { "вес ${num(it)}" },
        planVersion?.let { "план v$it" },
        "тренировка $workoutId",
    )
    appendLine(head.joinToString(" · "))
    val t = totals
    appendLine(
        listOfNotNull(
            "подходов ${t.setsDone} из ${t.setsPlanned}",
            t.setsSkipped.takeIf { it > 0 }?.let { "пропущено $it" },
            t.setsAdded.takeIf { it > 0 }?.let { "сверх плана $it" },
            "рабочих ${t.workSets}",
            "объём ${num(round(t.volumeKg))} кг" + (t.volumeUnknownSets.takeIf { it > 0 }?.let { " (+$it без веса)" } ?: ""),
            t.timeUnderLoadSec.takeIf { it > 0 }?.let { "под нагрузкой ${it}с" },
        ).joinToString(" · "),
    )
    heartRate?.let { appendLine("пульс ср ${it.avgBpm} · макс ${it.maxBpm} · по браслету ${it.coveredMin} мин") }
    if (measurements.isNotEmpty()) appendLine("замеры: " + measurements.joinToString(", ") { "${it.type} ${num(it.value)} ${it.unit}" })
    volumeRecord?.let { appendLine("рекорд объёма: ${num(round(t.volumeKg))} кг, было ${num(round(it.volumeKg))} кг · ${it.date.dmy()}") }
    comment?.takeIf { it.isNotBlank() }?.let { appendLine("комментарий: ${quote(it)}") }

    val prev = previous.associateBy { it.exerciseId }
    var blockStart = startedAt
    for (b in blocks) {
        val sets = b.items.flatMap { it.sets }
        val doneAt = sets.mapNotNull { it.fact?.doneAt }
        val passes = sets.filter { it.fact != null }.maxOfOrNull { it.setNo } ?: 0
        val end = doneAt.maxOrNull()
        val span = end?.let {
            val m = minutes(blockStart, it)
            val perPass = if (passes > 1) " (${m / passes}/проход)" else ""
            " · ${minutes(startedAt, blockStart)}–${minutes(startedAt, it)} мин$perPass"
        } ?: ""
        val hr = b.heartRate?.let { " · пульс ${it.avgBpm}/${it.maxBpm}" } ?: ""
        appendLine("[${ROLE.getValue(b.role)}] ${b.title ?: ""} · $passes прох.$span$hr".replace("]  ·", "] ·"))
        end?.let { blockStart = it }
        for (item in b.items) appendItem(item, prev[item.exerciseId], names, planNotes)
    }
    if (unplaced.isNotEmpty()) appendLine("вне раскладки: " + unplaced.joinToString(" ") { it.text() })
}.trimEnd()

private fun StringBuilder.appendItem(item: ItemComparison, prev: PreviousResult?, names: (Uuid) -> String?, planNotes: Boolean) {
    val flags = listOfNotNull(
        "♥".takeIf { item.liked },
        "👎".takeIf { item.disliked },
        "(на сторону)".takeIf { item.sets.any { it.fact?.perSide == true } },
        "(добавлено)".takeIf { item.added },
        "(убрано)".takeIf { item.removed },
        item.replacedFrom?.let { "(замена: вместо ${names(it) ?: it})" },
    )
    val tokens = item.sets.map { s ->
        when (s.status) {
            SetStatus.SKIPPED -> Token(s.target?.load(), "—", skipped = true)
            SetStatus.ADDED -> s.fact!!.token("+", record = s.record != null)
            SetStatus.DONE -> s.fact!!.let { f -> if (f.exerciseId == null) f.token(record = s.record != null) else f.token(record = s.record != null).let { Token("до замены ${it.load ?: ""}".trim(), it.text) } }
        }
    }
    val parts = listOfNotNull(
        tokens(tokens),
        item.sets.mapNotNull { it.target }.takeIf { it.isNotEmpty() }?.let { "цель ${renderTargets(it)}" },
        prev?.let { "было ${renderSets(it.sets)}" },
    )
    appendLine("  ${(listOf(item.name ?: item.exerciseId.toString()) + flags).joinToString(" ")}: ${parts.joinToString(" | ")}")
    item.comment?.takeIf { it.isNotBlank() }?.let { appendLine("    владелец: ${quote(it)}") }
    if (planNotes) item.note?.takeIf { it.isNotBlank() }?.let { appendLine("    план: ${quote(it)}") }
}

private val TYPE = mapOf(
    RecordType.WEIGHT_REPS to "вес×повторы",
    RecordType.REPS to "повторы",
    RecordType.TIME to "время",
    RecordType.WEIGHT_TIME to "вес×время",
)

/** Тренировок без нового рекорда, после которых говорим «плато». */
const val PLATEAU_SESSIONS = 3

/**
 * История упражнений: шапка с рекордом и длиной плато, по строке на тренировку из окна, лучшая
 * за каждый месяц до окна, решения журнала. Строка тренировки: день, подходы, Σ, тренд, цель.
 */
fun List<ExerciseHistory>.toText(journalLimit: Int = 5): String = joinToString("\n\n") { h ->
    buildString {
        val head = listOfNotNull(
            h.name ?: h.exerciseId.toString(),
            TYPE.getValue(h.recordType) + if (h.perSide) ", на сторону" else "",
            if (h.sessions == 0) "не делал" else "${h.sessions} трен. с ${h.first!!.dmy()}",
            "id ${h.exerciseId}",
        )
        appendLine(head.joinToString(" · "))
        h.record?.let { r ->
            val plateau = if (h.sinceRecord >= PLATEAU_SESSIONS) " — плато" else ""
            appendLine("  рекорд ${r.date.dm()}: ${r.best?.text() ?: "?"} · после него ${h.sinceRecord} трен.$plateau")
        }
        for (s in h.recent) appendSession(s, h.recordType)
        for (m in h.earlier) {
            val b = m.best
            appendLine("  ${m.month}: ${m.sessions} трен., лучшая ${b.date.dm()} ${renderSets(b.sets)}")
        }
        // Действующие решения — все, пересмотренные — сколько влезет в лимит
        val (active, revised) = h.journal.partition { it.revisedBy == null }
        for (j in active + revised.take((journalLimit - active.size).coerceAtLeast(0))) {
            val mark = if (j.revisedBy != null) " (пересмотрено)" else ""
            appendLine("  журнал ${j.date.dm()}$mark: ${quote(j.decision)} — почему: ${quote(j.reason)} · пересмотр: ${quote(j.review)}")
        }
    }.trimEnd()
}

private fun StringBuilder.appendSession(s: HistorySession, type: RecordType) {
    val line = listOfNotNull(
        renderSets(s.sets),
        total(s.sets),
    ).joinToString(" ") + s.trend.mark() + (if (s.liked) " ♥" else "") + (if (s.disliked) " 👎" else "")
    val target = s.targets.takeIf { it.isNotEmpty() }?.let { " | цель ${renderTargets(it)}" } ?: ""
    appendLine("  ${s.date.dm()} $line$target")
    s.comment?.let { appendLine("      владелец: ${quote(it)}") }
}

private val GROUP = mapOf(
    BodyGroup.CHEST to "грудь",
    BodyGroup.SHOULDERS to "плечи",
    BodyGroup.ARMS to "руки",
    BodyGroup.CORE to "кор",
    BodyGroup.LEGS to "ноги",
    BodyGroup.GLUTES to "ягодицы",
    BodyGroup.BACK to "спина",
)

/** Недели, старые сначала: по строке на неделю. */
fun List<WeekSummary>.toText(): String = joinToString("\n") { w ->
    val period = "${w.from.dm()}–${w.to.dm()}"
    if (w.workouts == 0) return@joinToString "$period: нет тренировок"
    val unrated = w.workSets - w.easy - w.normal - w.hard
    listOfNotNull(
        "$period: ${w.workouts} трен. (${w.minutes.joinToString(", ")} мин)",
        "рабочих ${w.workSets}: ↑${w.easy} ✓${w.normal} ✕${w.hard}" + (if (unrated > 0) " без оценки $unrated" else ""),
        "сверх плана ${w.added}, пропущено ${w.skipped}",
        "объём ${num(round(w.volumeKg / 100) / 10)} т",
        w.bodyweightKg?.let { "вес ${num(it)}" },
        w.groups.filter { it.sets > 0 }.joinToString(" ") { "${GROUP.getValue(it.group)} ${num(it.sets)}" }.ifEmpty { null },
    ).joinToString(" · ")
}

/**
 * Журнал тренера, новые сначала: запись — шапка с решением, обоснование, условие пересмотра,
 * ссылки. [names] — названия упражнений; без [revisedIds] вместо id закрытых решений — их число:
 * в `brief` они не нужны, а запись «закрыто: итоги» закрывает десятки.
 */
fun List<JournalEntry>.toText(revisedIds: Boolean = true, names: (Uuid) -> String? = { null }): String = joinToString("\n") { j ->
    val about = j.exerciseIds.map { names(it) ?: it.toString() }.takeIf { it.isNotEmpty() }?.joinToString(", ", " [", "]") ?: ""
    val state = when {
        j.deletedAt != null -> " (в корзине)"
        j.revisedBy != null -> " (пересмотрено)"
        else -> ""
    }
    val links = listOfNotNull(
        "id ${j.id}",
        j.revises.takeIf { it.isNotEmpty() }?.let { "пересматривает ${if (revisedIds) it.joinToString(", ") else it.size.toString()}" },
        j.revisedBy?.let { "пересмотрено записью $it" },
        j.workoutId?.let { "тренировка $it" },
        j.planId?.let { "план $it" },
    )
    buildString {
        appendLine("${j.date.dmy()}$about$state решение: ${quote(j.decision)}")
        appendLine("  почему: ${quote(j.reason)}")
        appendLine("  пересмотр: ${quote(j.review)}")
        append("  ${links.joinToString(" · ")}")
    }
}

/** Сколько символов решения оставляет короткая строка: пересмотренная запись, «программа сейчас». */
const val JOURNAL_SHORT_DECISION = 100

/** Начало решения в кавычках: переводы строк — « / », длиннее [JOURNAL_SHORT_DECISION] — с «…». */
private fun shortDecision(decision: String): String {
    val text = quote(decision).removeSurrounding("«", "»")
    return "«" + (if (text.length > JOURNAL_SHORT_DECISION) text.take(JOURNAL_SHORT_DECISION).trimEnd() + "…" else text) + "»"
}

/**
 * Пересмотренные записи для `brief` — строкой на запись: день, упражнения, начало решения.
 * Обоснование и ссылки — в `journal list`: действующее решение их уже пересказывает.
 */
fun List<JournalEntry>.toShortText(names: (Uuid) -> String? = { null }): String = joinToString("\n") { j ->
    val about = j.exerciseIds.map { names(it) ?: it.toString() }.takeIf { it.isNotEmpty() }?.joinToString(", ", " [", "]") ?: ""
    "${j.date.dm()}$about ${shortDecision(j.decision)}"
}

/** Последняя отметка владельца в истории: `♥ 18.11`, `👎 25.11`. В справочнике и профиле отметок нет. */
private fun ExerciseHistory.ownerMark(): String? =
    (recent + earlier.map { it.best }).firstOrNull { it.liked || it.disliked }
        ?.let { s -> (if (s.liked) "♥" else "👎") + " " + s.date.dm() }

/**
 * «Программа сейчас» для `brief` — по строке на упражнение основных блоков: последний факт и
 * плато, не начатые планы с целью ближайшего, действующее решение журнала (самое новое; если их
 * больше — сколько ещё). Сначала упражнения планов — по дате плана и в его порядке, потом
 * остальные из [history]. [names] — названия упражнений, которых нет в истории.
 */
fun programText(
    history: List<ExerciseHistory>,
    plans: List<Plan>,
    journal: List<JournalEntry>,
    names: (Uuid) -> String? = { null },
): String {
    // Упражнение → не начатые планы с ним по дате → его цели в плане (все строки основных блоков)
    val planned = linkedMapOf<Uuid, LinkedHashMap<Plan, MutableList<TargetSet>>>()
    for (p in plans.filter { it.status != PlanStatus.STARTED && it.deletedAt == null }.sortedBy { it.date }) {
        for (b in p.body.blocks.filter { it.role == BlockRole.MAIN }) for (i in b.items) {
            planned.getOrPut(i.exerciseId) { linkedMapOf() }.getOrPut(p) { mutableListOf() } += i.sets
        }
    }
    val byId = history.associateBy { it.exerciseId }
    val live = journal.filter { it.revisedBy == null && it.deletedAt == null }
        .sortedWith(compareByDescending<JournalEntry> { it.date }.thenByDescending { it.createdAt })
    return (planned.keys + byId.keys).joinToString("\n") { id ->
        val h = byId[id]
        val mark = h?.ownerMark()?.let { " $it" } ?: ""
        val fact = h?.let { (it.recent.firstOrNull() ?: it.earlier.firstOrNull()?.best) }?.let { s ->
            "${s.date.dm()} ${renderSets(s.sets)}${s.trend.mark()}" +
                (if (h.sinceRecord >= PLATEAU_SESSIONS) " · плато ${h.sinceRecord}" else "")
        } ?: "не делал"
        val plan = planned[id]?.entries?.let { ps ->
            val first = ps.first()
            "план ${first.key.date.weekday()} ${first.key.date.dm()}: ${renderTargets(first.value)}" +
                ps.drop(1).joinToString("") { "; ${it.key.date.weekday()} ${it.key.date.dm()}" }
        } ?: "нет в планах"
        val decisions = live.filter { id in it.exerciseIds }
        val decision = decisions.firstOrNull()?.let { j -> "решение ${j.date.dm()}: ${shortDecision(j.decision)}" } ?: "решения нет"
        // Закрыть — готовыми ключами: новое решение пересматривает все действующие про упражнение
        val revises = decisions.joinToString(" ") { "--revises ${it.id}" }
        val close = when {
            decisions.isNotEmpty() && id !in planned -> " · выпало из планов — закрой: $revises"
            decisions.size > 1 -> " · ещё действующих ${decisions.size - 1} — новое решение с $revises"
            else -> ""
        }
        "${h?.name ?: names(id) ?: id}$mark: $fact | $plan | $decision$close"
    }
}
