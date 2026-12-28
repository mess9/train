package train.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.uuid.Uuid

// Состав плана проверяет код, а не агент пересчётом (ADR 0018): правила алгоритмические

/** Замечание к составу плана: [error] — такой план не записывать, иначе — посмотреть и решить. */
@Serializable
data class PlanIssue(val error: Boolean, val text: String)

/**
 * Правила состава плана: блоки на месте и по порядку, веса с шагом владельца, гантели собираются
 * из набора, перестановок немного, шаги оборудования есть, корзины ровные. Шаг, предел перестановок
 * и обязательность разминки с заминкой — в [Profile.coach]. [exercises] — упражнения плана из
 * справочника; чего там нет — ошибка. Пусто — состав в порядке.
 */
fun checkPlan(body: PlanBody, exercises: Map<Uuid, Exercise>, profile: Profile): List<PlanIssue> = buildList {
    fun err(text: String) = add(PlanIssue(true, text))
    fun warn(text: String) = add(PlanIssue(false, text))
    fun name(id: Uuid) = exercises[id]?.nameRu ?: id.toString()
    val rules = profile.coachRules
    val labels = blockLabels(body.blocks)
    val items = body.blocks.flatMap { it.items }

    items.map { it.exerciseId }.distinct().filter { it !in exercises }.forEach { err("нет в справочнике: $it") }

    val roles = body.blocks.map { it.role }
    val required = BlockRole.entries.filter {
        when (it) {
            BlockRole.WARMUP -> rules.warmup
            BlockRole.MAIN -> true
            BlockRole.COOLDOWN -> rules.cooldown
        }
    }
    required.filter { it !in roles }.forEach { err("нет блока ${it.name}: в каждом плане ${required.joinToString(", ")}") }
    if (roles != roles.sorted()) err("блоки не по порядку WARMUP → MAIN → COOLDOWN: ${roles.joinToString(" → ")}")

    body.blocks.forEachIndexed { bi, b ->
        for (i in b.items) i.sets.forEachIndexed { si, s ->
            listOfNotNull(s.weight, s.extraWeight).filter { roundWeight(it) != it || it % rules.weightStep != 0.0 }.forEach { w ->
                err("${labels[bi]} · ${name(i.exerciseId)}, подход ${si + 1}: вес ${kg(w)} — только с шагом ${kg(rules.weightStep)} кг")
            }
        }
    }

    val gear = profile.gear?.takeIf { it.handles.isNotEmpty() }
    val needs = body.dumbbellNeeds({ exercises[it]?.implements ?: 1 }, { exercises[it]?.nameRu })
    if (gear != null && needs.isNotEmpty()) {
        val gp = gear.schedule(needs)
        gp.missing.forEach { n ->
            val what = (n.weights.map { kg(it) } + listOfNotNull(n.load?.let { "груз ${kg(it)}" })).joinToString(" + ")
            err("не собрать из набора: ${n.at}: $what — ближайшее: gym dumbbell setup")
        }
        if (gp.missing.isEmpty() && gp.slowChanges > rules.slowChanges) {
            warn("долгих перестановок гантелей ${gp.slowChanges}, ориентир владельца — до ${rules.slowChanges}: поменяй веса или порядок, иначе скажи в отчёте")
        }
        if (body.equipment.isEmpty()) warn("гантели нужны, а шагов оборудования нет: gym dumbbell plan <id> --apply, потом турник, коврик")
    }

    val baskets = profile.baskets.orEmpty()
    if (baskets.isNotEmpty()) {
        val basketOf = baskets.flatMap { b -> b.exerciseIds.map { it to b } }.toMap()
        val loose = body.blocks.filter { it.role == BlockRole.MAIN }.flatMap { it.items }
            .map { it.exerciseId }.distinct().filter { it !in basketOf }
        if (loose.isNotEmpty()) warn("без корзины в основных блоках: ${loose.joinToString(", ") { name(it) }} — впиши в profile.baskets")
        fun count(its: List<BlockItem>) = baskets.map { b -> b to its.count { basketOf[it.exerciseId] == b } }
        val total = count(items)
        if (total.filter { it.first.even }.map { it.second }.distinct().size > 1) {
            val perBlock = body.blocks.mapIndexedNotNull { bi, b ->
                count(b.items).filter { it.second > 0 }.takeIf { it.isNotEmpty() }?.let { "${labels[bi]}: ${it.countText()}" }
            }
            warn("корзины неровные: ${total.countText()} (${perBlock.joinToString("; ")})")
        }
    }
}

private fun List<Pair<Basket, Int>>.countText() = joinToString(" · ") { (b, n) -> "${b.name} $n" }

/** Подпись блока в замечаниях: его название, иначе роль и номер среди блоков этой роли. */
private fun blockLabels(blocks: List<Block>): List<String> {
    val seen = mutableMapOf<BlockRole, Int>()
    return blocks.map { b ->
        val n = (seen[b.role] ?: 0) + 1
        seen[b.role] = n
        b.title?.takeIf { it.isNotBlank() } ?: "${b.role.name} $n"
    }
}

/** Замечания текстом: ошибки первыми. */
fun List<PlanIssue>.issuesText(): String =
    sortedByDescending { it.error }.joinToString("\n") { (if (it.error) "ошибка: " else "внимание: ") + it.text }

/**
 * Поля вывода `plan get`, которых нет во вводе (`id`, `version`, `status`…): их отбрасываем,
 * остальное разбирается строго — опечатка в имени поля даёт ошибку, а не теряется.
 */
val PLAN_OUTPUT_ONLY: Set<String> = names(Plan.serializer().descriptor) - names(PlanPut.serializer().descriptor)

private fun names(d: SerialDescriptor) = (0 until d.elementsCount).map(d::getElementName).toSet()

/**
 * План, который прислал агент: ID — [id], поле `id` в самом JSON или новый. Вывод `plan get` годится
 * как есть. Ошибка — [IllegalArgumentException] с текстом для агента.
 */
fun decodePlan(text: String, id: Uuid? = null): Pair<Uuid, PlanPut> {
    val json = try {
        TrainJson.parseToJsonElement(text) as? JsonObject
    } catch (e: SerializationException) {
        throw IllegalArgumentException("не JSON-объект: ${e.message}")
    } ?: throw IllegalArgumentException("не JSON-объект")
    val planId = id ?: (json["id"] as? JsonPrimitive)?.content
        ?.let { s -> runCatching { Uuid.parse(s) }.getOrElse { throw IllegalArgumentException("не UUID: $s") } } ?: newId()
    val body = try {
        decodeStrict(PlanPut.serializer(), JsonObject(json - PLAN_OUTPUT_ONLY).toString())
    } catch (e: IllegalArgumentException) {
        throw IllegalArgumentException("план не разобран: ${e.message}")
    }
    return planId to body
}
