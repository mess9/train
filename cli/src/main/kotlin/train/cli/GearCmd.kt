package train.cli

import com.github.ajalt.clikt.core.BadParameterValue
import com.github.ajalt.clikt.parameters.arguments.argument
import com.github.ajalt.clikt.parameters.arguments.convert
import com.github.ajalt.clikt.parameters.arguments.multiple
import com.github.ajalt.clikt.parameters.options.convert
import com.github.ajalt.clikt.parameters.options.flag
import com.github.ajalt.clikt.parameters.options.option
import train.core.Gear
import train.core.PlanPut
import train.core.Profile
import train.core.coachRules
import train.core.decodeStrict
import train.core.planReport
import train.core.present
import train.core.problems
import train.core.setupReport
import train.core.toText
import train.core.weightsReport

// Набор разборных гантелей и расчёт сборок (ADR 0017): считает core, здесь — ввод и вывод

/** Команда расчёта: набор берёт из профиля. */
abstract class DumbbellCommand(name: String, about: String) : TextCommand(name, about) {
    /** Набор из профиля; нет — ошибка с подсказкой. */
    protected suspend fun gear(): Gear = api.profile().requireGear()

    protected fun Profile.requireGear(): Gear =
        gear?.takeIf { it.present.isNotEmpty() } ?: fail("набор гантелей не задан — `gym gear put`")
}

class GearGet : TextCommand("get", "Набор гантелей: грифы, блины, груз без грифа и что собирается (до 0,5)") {
    override suspend fun exec() {
        val g = api.profile().gear
        if (json) out(g ?: Gear()) else echo(g?.toText()?.ifEmpty { null } ?: "набор не задан — `gym gear put`")
    }
}

class GearPut : TextCommand(
    "put",
    """
    Заменить набор гантелей целиком; остальной профиль не меняется. JSON (вывод `gear get --json`):
    {handles: [{name, weight, sleeveMm, count, quick?, lengthMm?, material?}],
     plates: [{label, weight, thicknessMm, count, material?}],
     loose: [{name, weight, count}]}.
    weight — фактический, взвешенный, кг; sleeveMm — место под блины на одной стороне, сколько влезает
    на деле; quick — блины меняются за секунды; material — «пластик», «металл». Покупка — ещё строка
    того же вида.
    """.trimIndent(),
) {
    private val file by argument(help = "файл JSON или - для stdin")
    override suspend fun exec() {
        val g = runCatching { decodeStrict(Gear.serializer(), readInput(file)) }
            .getOrElse { fail("набор не разобран: ${it.message}") }
        g.problems().takeIf { it.isNotEmpty() }?.let { fail("набор: " + it.joinToString("; ")) }
        val saved = api.putProfile(api.profile().copy(gear = g)).gear ?: Gear()
        if (json) out(saved) else echo(saved.toText())
    }
}

/** Вес в кг: «16,5» и «16.5». */
private fun kgValue(s: String): Double =
    s.replace(',', '.').toDoubleOrNull()?.takeIf { it > 0 } ?: throw BadParameterValue("вес в кг больше нуля: $s")

class DumbbellWeights : DumbbellCommand("weights", "Какие веса собираются на каждом грифе (до 0,5) и из каких блинов на сторону") {
    override suspend fun exec() {
        val r = gear().weightsReport()
        if (json) out(r.out) else echo(r.text)
    }
}

class DumbbellSetup : DumbbellCommand(
    "setup",
    """
    Собрать гантели сразу: веса через пробел, по одному на гантель — `12 12` пара, `16 4` разные.
    --load — ещё груз без грифа (рюкзак, вес на бёдрах) из того, что осталось: блины, пустые грифы, бутылки.
    Не собирается — ближайшие веса.
    """.trimIndent(),
) {
    private val weights by argument(help = "вес каждой гантели, кг").convert { kgValue(it) }.multiple()
    private val load by option("--load", help = "груз без грифа, кг").convert { kgValue(it) }

    override suspend fun exec() {
        if (weights.isEmpty() && load == null) fail("нужен вес гантели или --load")
        val r = gear().setupReport(weights, load)
        if (json) out(r.out) else echo(r.text)
    }
}

class DumbbellPlan : DumbbellCommand(
    "plan",
    """
    Гантели и груз по ходу плана: что собрать в начале и что переставлять перед подходами, с учётом
    проходов круга. Долгие грифы перебираются реже быстрых. --apply — записать шаги в body.equipment
    плана (новая версия; начатый план не меняется).
    """.trimIndent(),
) {
    private val id by argument().uuid()
    private val apply by option("--apply", help = "записать шаги в план").flag()

    override suspend fun exec() {
        val profile = api.profile()
        val g = profile.requireGear()
        val plan = api.plan(id)
        val ids = plan.body.blocks.flatMap { b -> b.items.map { it.exerciseId } }.toSet()
        // Справочник не ответил — не гадать: одна гантель вместо пары испортит шаги плана
        val r = g.planReport(plan.body, ids.map { api.exercise(it) }, profile.coachRules)
        if (apply) {
            val put = PlanPut(plan.date, plan.title, plan.body.copy(equipment = r.out.steps), baseVersion = plan.version)
            when (val r = api.putPlan(id, put)) {
                is train.client.PutResult.Accepted -> Unit
                is train.client.PutResult.Conflict -> fail(
                    r.current.startedAt?.let { "план уже начат ($it) — меняется только новый план" } ?: "план изменился, пока считали — повтори",
                    409,
                )
            }
        }
        if (json) out(r.out) else echo(r.text + if (apply) "\nзаписано в план" else "")
    }
}
