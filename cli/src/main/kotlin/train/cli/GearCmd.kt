package train.cli

import com.github.ajalt.clikt.core.BadParameterValue
import com.github.ajalt.clikt.parameters.arguments.argument
import com.github.ajalt.clikt.parameters.arguments.convert
import com.github.ajalt.clikt.parameters.arguments.multiple
import com.github.ajalt.clikt.parameters.options.convert
import com.github.ajalt.clikt.parameters.options.flag
import com.github.ajalt.clikt.parameters.options.option
import kotlinx.serialization.Serializable
import train.core.Dumbbell
import train.core.Gear
import train.core.PlanPut
import train.core.Profile
import train.core.coachRules
import train.core.decodeStrict
import train.core.describe
import train.core.dumbbellNeeds
import train.core.equipmentSteps
import train.core.kg
import train.core.nearest
import train.core.packText
import train.core.present
import train.core.problems
import train.core.roundWeight
import train.core.schedule
import train.core.setup
import train.core.sideText
import train.core.toText
import train.core.weight
import train.core.weights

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

@Serializable
data class BuildOut(val handle: String, val weight: Double, val exact: Double, val side: String)

private fun Gear.out(d: Dumbbell) = BuildOut(handles[d.handle].name, roundWeight(weight(d)), weight(d), sideText(d.side))

class DumbbellWeights : DumbbellCommand("weights", "Какие веса собираются на каждом грифе (до 0,5) и из каких блинов на сторону") {
    override suspend fun exec() {
        val g = gear()
        val all = g.present.flatMap { h -> g.weights(h).map { g.out(it.second) } }
        if (json) return out(all)
        echo(
            g.present.joinToString("\n\n") { h ->
                val hd = g.handles[h]
                "${hd.name} ×${hd.count}, блины меняются ${if (hd.quick) "быстро" else "долго"}:\n" +
                    g.weights(h).joinToString("\n") { (w, d) -> "  ${kg(w)} — ${kg(g.weight(d))}: ${g.sideText(d.side)}" }
            },
        )
    }
}

@Serializable
data class SetupOut(
    /** Пусто, если гантели не собираются вместе: тогда смотри [nearest]. */
    val dumbbells: List<BuildOut>,
    val nearest: List<NearOut> = emptyList(),
    val load: Double? = null,
    /** Груз: что положить и точный вес; `null` при [load] — не собрать. */
    val pack: String? = null,
)

@Serializable
data class NearOut(val weight: Double, val below: Double?, val above: Double?)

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
        val g = gear()
        // Гантели подбираются так, чтобы на груз осталось; иначе — лучшие гантели без груза
        val got = g.setup(weights, load)
        val built = got?.dumbbells
        val nearest = if (built == null) weights.distinct().map { w -> g.nearest(w).let { NearOut(roundWeight(w), it.first, it.second) } } else emptyList()
        val pack = got?.pack
        val res = SetupOut(
            dumbbells = built.orEmpty().map { g.out(it.second) },
            nearest = nearest,
            load = load?.let { roundWeight(it) },
            pack = pack?.let { g.packText(it) },
        )
        if (json) return out(res)
        echo(
            buildList {
                if (built == null) {
                    add("не собрать ${weights.joinToString(" + ") { kg(roundWeight(it)) }} из набора")
                    nearest.forEach { n ->
                        val near = listOfNotNull(n.below, n.above).distinct().joinToString(" или ") { kg(it) }
                        add("  ${kg(n.weight)}: " + if (n.below == n.weight) "собирается отдельно, вместе с остальными — нет" else "ближайшие $near")
                    }
                }
                built?.forEach { add(g.describe(it.second)) }
                if (load != null && built != null) add("груз: " + (res.pack ?: "${kg(res.load!!)} из оставшегося не собрать"))
            }.joinToString("\n"),
        )
    }
}

@Serializable
data class GearPlanOut(
    val steps: List<train.core.EquipmentStep>,
    val slowChanges: Int,
    val quickChanges: Int,
    val packChanges: Int,
    val missing: List<String>,
)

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
        val ex = ids.map { api.exercise(it) }.associateBy { it.id }
        val needs = plan.body.dumbbellNeeds({ ex[it]?.implements ?: 1 }, { ex[it]?.nameRu })
        val gp = g.schedule(needs)
        val steps = g.equipmentSteps(gp)
        val res = GearPlanOut(
            steps, gp.slowChanges, gp.quickChanges, gp.packChanges,
            gp.missing.map { n -> n.at + ": " + (n.weights.map { kg(it) } + listOfNotNull(n.load?.let { "груз ${kg(it)}" })).joinToString(" + ") },
        )
        if (apply) {
            val put = PlanPut(plan.date, plan.title, plan.body.copy(equipment = steps), baseVersion = plan.version)
            when (val r = api.putPlan(id, put)) {
                is train.client.PutResult.Accepted -> Unit
                is train.client.PutResult.Conflict -> fail(
                    r.current.startedAt?.let { "план уже начат ($it) — меняется только новый план" } ?: "план изменился, пока считали — повтори",
                    409,
                )
            }
        }
        if (json) return out(res)
        val slowLimit = profile.coachRules.slowChanges
        echo(
            buildList {
                if (steps.isEmpty()) add("гантели и груз в плане не нужны")
                steps.forEach { add("${it.at} → ${it.setup}") }
                add("перестановок: долгих ${res.slowChanges}, быстрых ${res.quickChanges}, груза ${res.packChanges}")
                if (res.slowChanges > slowLimit) add("долгих перестановок больше $slowLimit — поменяй веса или порядок")
                res.missing.forEach { add("не собрать: $it") }
                if (apply) add("записано в план")
            }.joinToString("\n"),
        )
    }
}
