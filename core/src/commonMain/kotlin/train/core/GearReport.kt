package train.core

import kotlinx.serialization.Serializable

// Ответы на вопросы агента про гантели (ADR 0017): данные для --json и текст. Нужны CLI и MCP

@Serializable
data class BuildOut(val handle: String, val weight: Double, val exact: Double, val side: String)

private fun Gear.out(d: Dumbbell) = BuildOut(handles[d.handle].name, roundWeight(weight(d)), weight(d), stackText(stack(d)))

/** Ответ и его текст. */
class Report<T>(val out: T, val text: String)

/** Какие веса собираются на каждом грифе и из каких блинов на сторону. */
fun Gear.weightsReport(): Report<List<BuildOut>> = Report(
    present.flatMap { h -> weights(h).map { out(it.second) } },
    present.joinToString("\n\n") { h ->
        val hd = handles[h]
        "${hd.name} ×${hd.count}, блины меняются ${if (hd.quick) "быстро" else "долго"}:\n" +
            weights(h).joinToString("\n") { (w, d) -> "  ${kg(w)} — ${kg(weight(d))}: ${stackText(stack(d))}" }
    },
)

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

/** Собрать гантели сразу, по весу на каждую, и груз [load] из того, что осталось. */
fun Gear.setupReport(weights: List<Double>, load: Double?): Report<SetupOut> {
    // Гантели подбираются так, чтобы на груз осталось; иначе — лучшие гантели без груза
    val got = setup(weights, load)
    val built = got?.dumbbells
    val nearest = if (built == null) weights.distinct().map { w -> nearest(w).let { NearOut(roundWeight(w), it.first, it.second) } } else emptyList()
    val res = SetupOut(
        dumbbells = built.orEmpty().map { out(it.second) },
        nearest = nearest,
        load = load?.let { roundWeight(it) },
        pack = got?.pack?.let { packText(it) },
    )
    val text = buildList {
        if (built == null) {
            add("не собрать ${weights.joinToString(" + ") { kg(roundWeight(it)) }} из набора")
            nearest.forEach { n ->
                val near = listOfNotNull(n.below, n.above).distinct().joinToString(" или ") { kg(it) }
                add("  ${kg(n.weight)}: " + if (n.below == n.weight) "собирается отдельно, вместе с остальными — нет" else "ближайшие $near")
            }
        }
        built?.forEach { add(describe(it.second)) }
        if (load != null && built != null) add("груз: " + (res.pack ?: "${kg(res.load!!)} из оставшегося не собрать"))
    }.joinToString("\n")
    return Report(res, text)
}

@Serializable
data class GearPlanOut(
    val steps: List<EquipmentStep>,
    val slowChanges: Int,
    val quickChanges: Int,
    val packChanges: Int,
    val missing: List<String>,
    /** Сколько блинов снять и надеть после начала, вместе с внешними ради корневых. */
    val plateMoves: Int = 0,
)

/** Гантели и груз по ходу плана: что собрать в начале и что переставлять; [exercises] — все упражнения плана. */
fun Gear.planReport(body: PlanBody, exercises: List<Exercise>, rules: Coach): Report<GearPlanOut> {
    val ex = exercises.associateBy { it.id }
    val gp = schedule(body.dumbbellNeeds({ ex[it]?.implements ?: 1 }, { ex[it]?.nameRu }))
    val res = GearPlanOut(
        equipmentSteps(gp), gp.slowChanges, gp.quickChanges, gp.packChanges,
        gp.missing.map { n -> n.at + ": " + (n.weights.map { kg(it) } + listOfNotNull(n.load?.let { "груз ${kg(it)}" })).joinToString(" + ") },
        gp.plateMoves,
    )
    val text = buildList {
        if (res.steps.isEmpty()) add("гантели и груз в плане не нужны")
        res.steps.forEach { add("${it.at} → ${it.setup}") }
        add("перестановок: долгих ${res.slowChanges}, быстрых ${res.quickChanges}, груза ${res.packChanges}; снять и надеть блинов: ${res.plateMoves}")
        if (res.slowChanges > rules.slowChanges) add("долгих перестановок больше ${rules.slowChanges} — поменяй веса или порядок")
        res.missing.forEach { add("не собрать: $it") }
    }.joinToString("\n")
    return Report(res, text)
}
