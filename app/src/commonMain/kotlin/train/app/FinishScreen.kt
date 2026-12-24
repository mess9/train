package train.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import train.core.BODYWEIGHT
import train.core.Comparison
import train.core.ItemComparison
import train.core.ItemOutcome
import train.core.Measurement
import train.core.RecordType
import train.core.SetValues
import train.core.Totals
import train.core.Workout
import train.core.bodyweightFor
import train.core.comment
import train.core.compare
import train.core.dislike
import train.core.like
import train.core.newId
import train.core.outcome
import train.core.outcomes
import train.core.setRecords
import train.core.setShares
import kotlin.math.roundToLong
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp

// Итог тренировки: одна сводка, сердечки, комментарий, вес и фото — всё к этой тренировке

@Composable
fun StatTile(label: String, value: String, modifier: Modifier, icon: Icon? = null) {
    Surface(modifier, radius = 14.dp) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                if (icon != null) Ico(icon, 14.dp, C.Muted)
                Txt(label, ts(12.sp, C.Muted), maxLines = 1)
            }
            Txt(value, ts(19.sp, weight = FontWeight.Bold), maxLines = 1)
        }
    }
}

/** Время · объём · подходы из плана. */
@Composable
fun TotalsRow(t: Totals) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        StatTile("Время", t.durationSec?.let { hms(it.seconds) } ?: "—", Modifier.weight(1f), Icon.Clock)
        StatTile("Объём", thousands(t.volumeKg.roundToLong()) + (if (t.volumeUnknownSets > 0) "*" else "") + " кг", Modifier.weight(1f), Icon.Dumbbell)
        StatTile("Подходы", if (t.setsPlanned > 0) "${t.setsPlanned - t.setsSkipped}/${t.setsPlanned}" else "${t.setsDone}", Modifier.weight(1f), Icon.Layers)
    }
    if (t.volumeUnknownSets > 0) {
        Gap(6.dp)
        val n = "${t.volumeUnknownSets} ${plural(t.volumeUnknownSets, "подхода", "подходов", "подходов")}"
        Txt("* без $n: не записан вес или повторы", T.small)
    }
}

fun ItemOutcome.icon() = when (this) {
    ItemOutcome.DONE -> Icon.Check
    ItemOutcome.PARTIAL -> Icon.Check
    ItemOutcome.SKIPPED -> Icon.Skip
    ItemOutcome.ADDED -> Icon.Plus
    ItemOutcome.REPLACED -> Icon.Swap
    ItemOutcome.REMOVED -> Icon.Close
}

fun ItemOutcome.color() = when (this) {
    ItemOutcome.DONE, ItemOutcome.ADDED -> C.Good
    ItemOutcome.PARTIAL, ItemOutcome.REPLACED -> C.Warn
    ItemOutcome.SKIPPED, ItemOutcome.REMOVED -> C.Faint
}

fun ItemOutcome.label(n: Int) = when (this) {
    ItemOutcome.DONE -> plural(n, "сделано", "сделано", "сделано")
    ItemOutcome.PARTIAL -> "не до конца"
    ItemOutcome.SKIPPED -> plural(n, "пропущено", "пропущено", "пропущено")
    ItemOutcome.ADDED -> plural(n, "добавлено", "добавлено", "добавлено")
    ItemOutcome.REPLACED -> plural(n, "заменено", "заменено", "заменено")
    ItemOutcome.REMOVED -> plural(n, "убрано", "убрано", "убрано")
}

/** Сводка по упражнениям значками: «✓ 5 сделано · ⊘ 1 пропущено · ♥ 2». */
@Composable
fun OutcomeChips(c: Comparison) {
    val o = c.outcomes()
    val hearts = c.blocks.sumOf { b -> b.items.count { it.liked } }
    val dislikes = c.blocks.sumOf { b -> b.items.count { it.disliked } }
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        ItemOutcome.entries.forEach { k ->
            val n = o[k] ?: 0
            if (n > 0) Chip(k.icon(), "$n ${k.label(n)}", k.color())
        }
        if (hearts > 0) Chip(Icon.Heart, "$hearts", C.Heart, fill = true)
        if (dislikes > 0) Chip(Icon.Dislike, "$dislikes", C.Dislike, fill = true)
    }
}

@Composable
private fun Chip(icon: Icon, text: String, color: Color, fill: Boolean = false) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Ico(icon, 14.dp, color, fill = fill)
        Txt(text, ts(12.sp, C.Soft, FontWeight.Medium), maxLines = 1)
    }
}

/** Подходы упражнения одной строкой: «80×10 · 80×8 · 75×8». */
fun factLine(item: ItemComparison, fallback: RecordType, implements: Int = 1): String =
    item.sets.mapNotNull { it.fact }.joinToString(" · ") { f -> short(f.recordType, SetValues(f.weight, f.reps, f.extraWeight, f.seconds), implements) }
        .ifEmpty { if (item.sets.isEmpty()) "без подходов" else "не сделано" }

/** Сравнение на телефоне — как `/compare` на сервере, пока тренировка не ушла. */
@Composable
fun rememberLocalComparison(app: AppState, w: Workout): Comparison {
    val s = app.session!!
    val bodyweight = bodyweightFor(w, app.cache.measurements)
    val best = (s.records ?: app.cache.records).without(w.id)
    return remember(w, s.sets, s.exercises, app.cache.exercises, s.previous, bodyweight, best) {
        // Подходы до замены ссылаются на прежнее упражнение — его в раскладке уже нет
        val ids = w.layout.blocks.flatMap { b -> b.items.flatMap { listOfNotNull(it.exerciseId, it.replacedFrom) } }.toSet() +
            s.sets.map { it.exerciseId }
        compare(w, s.sets, ids.mapNotNull { app.exercise(it) }.associateBy { it.id }, s.previous, bodyweight, best = best)
    }
}

@Composable
fun Finish(app: AppState) {
    val s = app.session
    val w = s?.workout
    if (w == null || w.active) {
        LaunchedEffect(Unit) { app.root(if (w != null) Screen.Workout else Screen.Home) }
        return
    }
    val c = rememberLocalComparison(app, w)
    LaunchedEffect(Unit) { app.progress.loadPhotos() }
    var text by remember(w.id) { mutableStateOf(w.comment.orEmpty()) }


    val bars = rememberFinishBars(app, w, c)
    val groups = remember(bars) { bars.values.toList() }
    val motion = rememberFinishMotion(app, w.id, groups)
    var expanded by rememberSaveable(w.id.toString()) { mutableStateOf(false) }
    Page {
        Row(Modifier.fillMaxWidth().padding(top = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Box(Modifier.graphicsLayer {
                        val t = motion.check
                        alpha = t
                        scaleX = if (t < 0.7f) 0.4f + t else 1f + (1f - t) / 3
                        scaleY = scaleX
                    }) { Ico(Icon.Check, 16.dp, C.Lime) }
                    Txt("Тренировка завершена", T.kicker)
                }
                Txt(app.workoutTitle(w), ts(23.sp, weight = FontWeight.Bold))
                Txt(w.startedAt.date().short() + " · " + w.startedAt.clock() + "–" + w.finishedAt!!.clock(), T.meta)
            }
            Btn("Готово", { app.leaveFinished(Screen.Home) })
        }
        if (bars.isNotEmpty()) SetBars(groups, Modifier.padding(top = 20.dp).fillMaxWidth().height(92.dp), motion = motion)
        FinishTotals(c.totals, motion)
        if (c.outcomes().keys.any { it != ItemOutcome.DONE }) {
            Gap(12.dp)
            OutcomeChips(c)
        }
        WorkoutRecords(app, c)

        val items = c.blocks.flatMap { it.items }
        Gap(16.dp)
        RowLine()
        Row(Modifier.fillMaxWidth().tap { expanded = !expanded }.padding(vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Txt("Упражнения · ${items.size}", T.strong, Modifier.weight(1f))
            val rated = items.count { it.liked || it.disliked }
            Txt(if (rated == 0) "Оценить" else "Оценено $rated из ${items.size}", T.meta)
            Ico(if (expanded) Icon.Up else Icon.Down, 18.dp)
        }
        RowLine()
        if (expanded) Surface(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
                val tints = tints(c.blocks.map { it.role })
                val rows = c.blocks.flatMapIndexed { bi, b -> b.items.map { Triple(b.blockId, tints[bi], it) } }
                rows.forEachIndexed { i, (block, tint, item) ->
                    if (i > 0) RowLine()
                    FinishItem(
                        app, item, tint, bars[item.itemId].orEmpty(),
                        onLike = { likeHaptic(!item.liked); app.act { like(block, item.itemId, !item.liked) } },
                        onDislike = { likeHaptic(!item.disliked); app.act { dislike(block, item.itemId, !item.disliked) } },
                    )
                }
            }
        }

        Section("Комментарий для агента")
        TextArea(text, {
            text = it
            app.act { comment(it) }
        }, "Как прошло, что болело, что поменять")

        Section("Вес после тренировки")
        WorkoutWeight(app, w)

        Section("Складки и фото")
        // Складки нужны раз в 2–4 недели — по кнопке, чтобы не растягивать экран каждый раз
        val folds = app.cache.measurements.filter { it.workoutId == w.id && !it.deleted && it.type in foldTypes }
        var calipers by remember(w.id) { mutableStateOf(false) }
        if (calipers) Folds(app, app.cache.measurements.filterNot { it.deleted })
        else {
            if (folds.isNotEmpty()) Txt("Записано: " + folds.joinToString(" · ") { "${foldLabel(it.type)} ${num(it.value)} мм" }, T.small, Modifier.padding(bottom = 8.dp))
            Btn(if (folds.isEmpty()) "Замерить складки" else "Перемерить складки", { calipers = true }, Modifier.fillMaxWidth(), Kind.Ghost)
        }

        Gap(8.dp)
        val photos = app.progress.photos.filter { it.workoutId == w.id }
        if (photos.isNotEmpty()) {
            PhotoGrid(app, photos)
            Gap(8.dp)
        }
        PhotoButtons(app, w.id)

        Gap(22.dp)
        Btn("Готово", { app.leaveFinished(Screen.Home) }, Modifier.fillMaxWidth(), big = true)
        Gap(8.dp)
        Btn("Все замеры и прогресс", { app.leaveFinished(Screen.Measurements) }, Modifier.fillMaxWidth(), Kind.Ghost)
    }
}

/** Подходы тренировки столбиками по упражнениям: те же доли, что потом покажет история; рекорд — с шапкой. */
@Composable
private fun rememberFinishBars(app: AppState, w: Workout, c: Comparison): Map<Uuid, List<SetBar>> {
    val s = app.session!!
    val best = (s.records ?: app.cache.records).without(w.id)
    return remember(c, s.sets, best) {
        val exercises = s.sets.mapNotNull { app.exercise(it.exerciseId) }.associateBy { it.id }
        val shares = setShares(s.sets, exercises, c.bodyweightKg, best)
        val records = setRecords(s.sets, exercises, c.bodyweightKg, best).keys
        val byItem = s.sets.filter { it.done && !it.deleted }.sortedBy { it.setNo }.groupBy { it.itemId }
        c.blocks.flatMap { it.items }.mapNotNull { item ->
            byItem[item.itemId]?.let { sets ->
                item.itemId to sets.map { SetBar(shares[it.id].barShare(), it.rating.barColor(), cap = it.id in records, rating = it.rating) }
            }
        }.toMap()
    }
}

/** Время, подходы и объём — строкой, без карточек. */
@Composable
private fun FinishTotals(t: Totals, motion: FinishMotion) {
    Row(Modifier.padding(top = 14.dp).fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Total(motion, t.durationSec?.let { minutesText(it / 60) } ?: "—", "время")
        Total(motion, if (t.setsPlanned > 0) "${t.setsPlanned - t.setsSkipped} из ${t.setsPlanned}" else "${t.setsDone}", "подходы")
        Total(motion, thousands(t.volumeKg.roundToLong()) + " кг", "объём")
    }
}

@Composable
private fun Total(motion: FinishMotion, value: String, label: String) {
    Column {
        val t = motion.light.value
        val glow = if (t < 0.16f) t / 0.16f else (1f - t) / 0.84f
        val color = if (t < 0.16f) lerp(C.Faint, Color.White, glow) else lerp(C.Text, Color.White, glow)
        val shadow = if (glow > 0f) Shadow(Color.White.copy(alpha = glow * 0.85f), blurRadius = 12f) else null
        Txt(value, ts(22.sp, color, FontWeight.Bold).copy(shadow = shadow), maxLines = 1)
        Txt(label, T.meta)
    }
}

/** Тонкая черта между строками карточки. */
@Composable
fun RowLine() = Box(Modifier.fillMaxWidth().height(1.dp).background(C.Line))

private val countWords = listOf("Один", "Два", "Три", "Четыре", "Пять", "Шесть", "Семь", "Восемь", "Девять")

@Composable
private fun WorkoutRecords(app: AppState, c: Comparison) {
    val sets = c.blocks.flatMap { it.items }.flatMap { item -> item.sets.mapNotNull { s ->
        s.record?.let { Triple(item, s.fact!!, it) }
    } }
    val n = sets.size + if (c.volumeRecord == null) 0 else 1
    if (n == 0) return
    val title = if (n == 1) "Рекорд" else "${countWords.getOrNull(n - 1) ?: n} ${plural(n, "рекорд", "рекорда", "рекордов")}"
    Txt(title, T.sec.silver(to = Color(0xFF9AA2AC)), Modifier.padding(top = 26.dp, bottom = 8.dp))
    RecordSurface(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) {
            c.volumeRecord?.let { old ->
                RecordRow("Объём", "Рекорд объёма", "${thousands(c.totals.volumeKg.roundToLong())} кг", "${thousands(old.volumeKg.roundToLong())} кг · ${old.date.dayMonth()}")
            }
            sets.forEachIndexed { i, (item, fact, old) ->
                if (i > 0 || c.volumeRecord != null) RowLine()
                val ex = app.exercise(old.exerciseId)
                val name = ex?.nameRu ?: item.name ?: "Упражнение"
                val implements = ex?.implements ?: 1
                val before = old.set
                RecordRow(
                    name, name, short(fact.recordType, SetValues(fact.weight, fact.reps, fact.extraWeight, fact.seconds), implements),
                    "${short(before.recordType, SetValues(before.weight, before.reps, before.extraWeight, before.seconds), implements)} · ${old.date.dayMonth()}",
                )
            }
        }
    }
}

@Composable
private fun RecordRow(name: String, label: String, value: String, before: String) {
    Row(
        Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = "$label — $value. Было $before" }.padding(vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Txt(name, T.strong, maxLines = 2)
            Txt("было $before", T.meta)
        }
        Txt(value, ts(19.sp, weight = FontWeight.Bold).silver(Color(0xFFF4F6F8)), maxLines = 1)
    }
}

@Composable
private fun FinishItem(app: AppState, item: ItemComparison, tint: Tint, bars: List<SetBar>, onLike: () -> Unit, onDislike: () -> Unit) {
    val ex = app.exercise(item.exerciseId)
    val out = item.outcome
    val grey = out == ItemOutcome.SKIPPED || out == ItemOutcome.REMOVED
    val name = item.name ?: ex?.nameRu ?: "упражнение"
    Row(Modifier.padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Thumb(app, ex, tint, 40.dp, Modifier.exerciseLink(app, item.exerciseId, item.name ?: ex?.nameRu), grey = grey)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Txt(item.name ?: ex?.nameRu ?: "Упражнение", ts(15.sp, if (grey) C.Muted else C.Text, FontWeight.SemiBold), Modifier.exerciseLink(app, item.exerciseId, item.name ?: ex?.nameRu), maxLines = 2)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (out != ItemOutcome.DONE) Ico(out.icon(), 13.dp, out.color())
                if (bars.isNotEmpty()) SetBars(listOf(bars.map { it.copy(cap = false) }), Modifier.width((bars.size * 8).dp).height(14.dp))
                Txt(factLine(item, ex?.recordType ?: RecordType.WEIGHT_REPS, ex?.implements ?: 1), T.meta, Modifier.weight(1f, fill = false), maxLines = 1)
            }
        }
        LikeBtn(Icon.Dislike, "Дизлайк: $name", item.disliked, Color(0xFF4A4028), C.Dislike, onDislike)
        LikeBtn(Icon.Heart, "Сердечко: $name", item.liked, Color(0xFF4A2C2E), C.Heart, onLike)
    }
}

@Composable
private fun LikeBtn(icon: Icon, label: String, on: Boolean, base: Color, tint: Color, onClick: () -> Unit) {
    Box(
        Modifier.size(44.dp).semantics { contentDescription = label }.tactile(if (on) base else C.Key, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Ico(icon, 20.dp, if (on) tint else C.Muted, fill = on) }
}

/** Взвешивание этой тренировки: по нему считан её объём, в истории оно рядом с ней. */
@Composable
fun WorkoutWeight(app: AppState, w: Workout) {
    val mine = app.cache.measurements.filter { it.type == BODYWEIGHT && it.workoutId == w.id && !it.deleted }.maxByOrNull { it.measuredAt }
    var value by remember(w.id, mine?.value) { mutableStateOf(mine?.value?.let(::num).orEmpty()) }
    val before = app.cache.measurements.filter { it.type == BODYWEIGHT && !it.deleted && it.workoutId != w.id && it.measuredAt <= w.startedAt }
        .maxByOrNull { it.measuredAt }
    val parsed = parseNum(value)?.takeIf { it in 20.0..400.0 }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        NumField(
            value, { value = it }, Modifier.weight(1f).height(48.dp), decimal = true,
            placeholder = before?.let { num(it.value) } ?: "—", style = ts(18.sp, weight = FontWeight.SemiBold), unit = "кг",
        )
        Btn(
            if (mine != null && parsed == mine.value) "Записан" else if (mine != null) "Исправить" else "Записать",
            {
                val v = parsed ?: return@Btn
                app.saveMeasurements(listOf(mine?.copy(value = v) ?: Measurement(newId(), BODYWEIGHT, v, "kg", Clock.System.now(), workoutId = w.id)))
            },
            Modifier.weight(1f), enabled = parsed != null && parsed != mine?.value,
        )
    }
    if (mine == null && before == null) {
        Gap(6.dp)
        Txt("Без взвешивания подходы с собственным весом не входят в объём", T.small)
    }
}
