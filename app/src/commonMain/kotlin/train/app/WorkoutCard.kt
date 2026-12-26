package train.app

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.uuid.Uuid
import train.core.BlockPasses
import train.core.LayoutBlock
import train.core.LayoutItem
import train.core.Rating
import train.core.RecordType
import train.core.SetFact
import train.core.SetRow
import train.core.SetValues
import train.core.TargetSet
import train.core.TimeInput
import train.core.addSet
import train.core.bodyweightFor
import train.core.edit
import train.core.last
import train.core.move
import train.core.rate
import train.core.restTimer
import train.core.roundWeight
import train.core.targetShare
import train.core.values

/**
 * Оценка = отметка. Новая отметка запускает отдых (по плану или открытый в круге) и остаётся видна
 * в свёрнутой карточке, снятая — убирает отдых.
 */
internal fun rate(app: AppState, b: LayoutBlock, item: LayoutItem, row: SetRow, r: Rating) {
    val now = Clock.System.now()
    app.act { rate(b.id, item.id, row.setNo, r, now) }
    when {
        !row.done -> {
            app.justRated = item.id to row.setNo
            val s = app.session ?: return haptic(r.haptic())
            val block = s.block(b.id) ?: return haptic(r.haptic())
            val bp = BlockPasses(block, s.sets)
            // Закрыл проход круга или всё упражнение — толчок «готово», иначе — толчок оценки
            val closed = (bp.circuit && bp.passClosed(row.setNo)) || bp.next(item) == null
            haptic(if (closed) Haptic.Pass else r.haptic())
            app.rest = bp.restTimer(item, row.setNo, now)
        }
        row.fact?.rating == r -> {
            haptic(Haptic.Undo)
            app.rest = null
            if (app.justRated == item.id to row.setNo) app.justRated = null
        }
        else -> haptic(r.haptic())
    }
}

internal fun Rating.haptic() = when (this) {
    Rating.EASY -> Haptic.Easy
    Rating.NORMAL -> Haptic.Normal
    Rating.HARD -> Haptic.Hard
}

/**
 * Компактная карточка упражнения: маленькая картинка, название и план одной строкой, подходы
 * столбиками, кебаб. Под ней — строки подходов: было, значения, оценка. Текущее упражнение
 * ([current]) приподнято: крупнее цифры и кнопки, серебряная кромка. Выполненное — серое и без
 * строк: переоткрыть — тапом по названию или через кебаб.
 */
@Composable
internal fun ExerciseCard(
    app: AppState,
    bp: BlockPasses,
    item: LayoutItem,
    tint: Tint,
    recordIds: Set<Uuid>,
    now: Instant,
    expanded: Boolean,
    reorder: Boolean,
    current: Boolean,
    first: Boolean,
    last: Boolean,
    editing: Set<String>,
    onEdit: (String) -> Unit,
    onToggle: () -> Unit,
    onMenu: () -> Unit,
    onRate: (SetRow, Rating) -> Unit,
) {
    val s = app.session ?: return
    val ex = app.exercise(item.exerciseId)
    val rows = bp.rows(item)
    val next = bp.next(item)
    val complete = next == null && rows.isNotEmpty()
    val grey = complete && !expanded
    val freshRecord = rows.firstOrNull { row ->
        row.fact?.id in recordIds && row.fact?.doneAt?.let { now - it in 0.seconds..2.seconds } == true
    }
    val shown = when {
        reorder -> emptyList()
        expanded -> rows
        else -> (bp.collapsedRows(item, app.justRated?.takeIf { it.first == item.id }?.second) + listOfNotNull(freshRecord))
            .distinctBy { it.setNo }.sortedBy { it.setNo }
    }
    val replacedName = item.replacedFrom?.let { app.exercise(it)?.nameRu }
    val implements = ex?.implements ?: 1
    val meta = if (complete) rows.mapNotNull { it.fact }.joinToString(" · ") { short(it.recordType, it.values, implements) } else itemMeta(item, replacedName, implements)
    val record = complete && rows.any { it.fact?.id in recordIds }
    val description = "${ex?.nameRu ?: "Упражнение"}: $meta" + if (record) " · рекорд" else ""
    val card = when {
        grey -> C.DoneCard
        current -> lerp(tint.card, tint.line, 0.65f)
        else -> tint.card.copy(alpha = 0.88f)
    }
    val pulse = remember(item.id) { Animatable(0f) }
    var rated by remember(item.id) { mutableStateOf<Int?>(null) }
    LaunchedEffect(rated) {
        if (rated != null && !reducedMotion()) {
            pulse.snapTo(1f)
            pulse.animateTo(0f, tween(Motion.QUICK))
        }
        rated = null
    }
    val rim by animateFloatAsState(if (current) 1f else 0f, motion(Motion.MOVE))
    val showRim by remember { derivedStateOf { rim > 0f } }
    // Идёт отсчёт отдыха — движется только его полоса. Открытый отдых без отсчёта длится и сам подход: он не в счёт
    val resting = app.rest?.until?.let { it > now } == true
    val raised = if (showRim) Modifier.graphicsLayer {
        shadowElevation = 8.dp.toPx() * rim
        shape = RoundedCornerShape(Round.M)
    }.livingRim(Round.M, still = resting) { rim } else Modifier
    Surface(raised.fillMaxWidth(), card, radius = Round.M) {
        Column {
            Row(Modifier.padding(start = 6.dp, top = if (current) 9.dp else 6.dp, bottom = 6.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Thumb(app, ex, tint, 40.dp, Modifier.exerciseLink(app, item.exerciseId, ex?.nameRu), grey = grey)
                Column(Modifier.weight(1f).clip(RoundedCornerShape(Round.S)).tapQuiet { haptic(Haptic.Tick); onToggle() }
                    .semantics { contentDescription = description }.padding(vertical = 2.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Txt(ex?.nameRu ?: "Упражнение не в справочнике", ts(if (current) 17.sp else 15.sp, if (grey) C.Done else C.Text, FontWeight.SemiBold), Modifier.weight(1f, fill = false), maxLines = 1)
                        if (item.liked) Ico(Icon.Heart, 14.dp, C.Heart, 1.5f, fill = true)
                        if (item.disliked) Ico(Icon.Dislike, 14.dp, C.Dislike, 1.5f, fill = true)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        Txt(meta, ts(12.sp, if (grey) C.Done else C.Muted), Modifier.weight(1f, fill = false), maxLines = 1)
                        if (record) Ico(Icon.Trophy, 14.dp, C.Silver)
                    }
                    item.comment?.let {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Ico(Icon.Note, 12.dp, if (grey) C.Done else C.Muted, 2f)
                            Txt(it, ts(12.sp, if (grey) C.Done else C.Soft), maxLines = 2)
                        }
                    }
                }
                val waiting = bp.circuit && next?.setNo != bp.currentPass
                val bars = rows.map { r ->
                    val color = when {
                        r.done -> r.fact?.rating.barColor()
                        r == next && !waiting -> C.Lime
                        else -> C.Dash
                    }
                    SetBar(app.setShare(item, r).barShare(), color, ring = !r.done && r == next && !waiting)
                }
                SetBars(listOf(bars), Modifier.width((bars.size * 11).coerceAtMost(66).dp).height(22.dp),
                    flash = { i -> if (rows[i].done && rows[i].setNo == rated) pulse.value else 0f })
                if (reorder) {
                    if (!first) ArrowBtn(Icon.Up, "Выше: ${ex?.nameRu.orEmpty()}") { app.act { move(bp.block.id, item.id, -1) } } else Box(Modifier.size(34.dp))
                    if (!last) ArrowBtn(Icon.Down, "Ниже: ${ex?.nameRu.orEmpty()}") { app.act { move(bp.block.id, item.id, 1) } } else Box(Modifier.size(34.dp))
                } else {
                    IconBtn(Icon.More, onMenu, 34.dp, label = "Меню: ${ex?.nameRu.orEmpty()}")
                }
            }
            if (shown.isNotEmpty() || expanded) {
                Column(Modifier.padding(start = 6.dp, end = 6.dp, bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    if (expanded) Txt("оценка = готово", ts(12.sp, C.Faint), Modifier.fillMaxWidth().padding(end = 2.dp), TextAlign.End)
                    shown.forEach { row ->
                        val key = rowKey(item, row.setNo)
                        if (row.done && key !in editing) {
                            DoneLine(
                                row, row.fact?.recordType ?: item.recordType, row.values(s.previous), implements,
                                was = short(item.recordType, row.last(s.previous)?.values).takeIf { expanded },
                                record = row.fact?.id in recordIds,
                                numbered = expanded,
                                Modifier.clip(RoundedCornerShape(Round.S)).tap { onEdit(key) },
                                flash = if (rated == row.setNo) ({ pulse.value }) else null,
                            )
                        } else {
                            SetLine(app, bp.block, item, row, current && row == next, s.previous, { set, rating ->
                                if (!set.done || set.fact?.rating != rating) rated = set.setNo
                                onRate(set, rating)
                            }, numbered = expanded, onNo = if (row.done) ({ onEdit(key) }) else null)
                            if (row.done) {
                                RemoveRowLink(row.setNo) {
                                    onEdit(key)
                                    removeRow(app, bp.block, item, row.setNo)
                                }
                            }
                        }
                    }
                    if (expanded) {
                        Box(
                            Modifier.padding(top = 4.dp).fillMaxWidth().tactile(C.Key) { app.act { addSet(bp.block.id, item.id) } }.padding(9.dp),
                            contentAlignment = Alignment.Center,
                        ) { Txt("+ подход", ts(14.sp, weight = FontWeight.SemiBold)) }
                    }
                }
            }
        }
    }
}

/** Подход долей от рекорда упражнения — высота столбика; `null` — сравнить не с чем. */
private fun AppState.setShare(item: LayoutItem, row: SetRow): Double? {
    val s = session ?: return null
    val fact = row.fact?.takeIf { it.done }
    val target = fact?.values?.target() ?: row.target ?: return null
    val weight = s.workout?.let { bodyweightFor(it, cache.measurements) }
    return targetShare(target, fact?.recordType ?: item.recordType, exercise(item.exerciseId), weight, s.records ?: cache.records)
}

private fun SetValues.target() = TargetSet(weight = weight, repsMin = reps, repsMax = reps, extraWeight = extraWeight, seconds = seconds)

/**
 * Выполненный подход: «15,5 кг × 12», плашка рекорда и оценка словом; тап открывает правку.
 * В раскрытой карточке ([numbered]) — ещё номер, время отметки и что было.
 */
@Composable
private fun DoneLine(
    row: SetRow,
    type: RecordType,
    values: SetValues,
    implements: Int,
    was: String?,
    record: Boolean,
    numbered: Boolean,
    modifier: Modifier = Modifier,
    flash: (() -> Float)? = null,
) {
    val rating = row.fact?.rating
    Row(
        modifier.semantics { contentDescription = setDescription(row.setNo, type, values, rating, implements, record) }
            .fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (numbered) SetNo(row.setNo, row.fact?.doneAt?.clock(), C.Muted)
        Txt(target(type, values.target(), implements).takeIf { short(type, values) != "—" } ?: "—", ts(14.sp, C.Soft, FontWeight.SemiBold), maxLines = 1)
        Txt(was?.takeIf { it != "—" }?.let { "было $it" }.orEmpty(), T.small, Modifier.weight(1f), maxLines = 1)
        if (record) RecordPlate()
        if (rating != null) Txt(rating.label(), ts(14.sp, lerp(rating.light(), Color.White, flash?.invoke() ?: 0f), FontWeight.Medium))
    }
}

/**
 * Строка подхода с полями и оценками: следующий, невыполненный или открытый для правки
 * выполненный. `onNo` — тап по номеру: свернуть правку обратно в серую строку.
 */
@Composable
private fun SetLine(
    app: AppState,
    block: LayoutBlock,
    item: LayoutItem,
    row: SetRow,
    big: Boolean,
    previous: List<SetFact>,
    onRate: (SetRow, Rating) -> Unit,
    /** Раскрытая карточка: строк несколько — нужен номер. */
    numbered: Boolean,
    onNo: (() -> Unit)? = null,
) {
    val v = row.values(previous)
    val type = row.fact?.recordType ?: item.recordType
    val kg = kgUnit(app.exercise(item.exerciseId)?.implements ?: 1)
    fun edit(change: SetValues.() -> SetValues) = app.act { edit(block.id, item.id, row.setNo, v.change()) }
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val sub = row.fact?.takeIf { it.done }?.doneAt?.clock() ?: if (row.target == null) "доп" else null
        if (numbered || onNo != null) Box(if (onNo != null) Modifier.clip(RoundedCornerShape(Round.S)).tap(onNo) else Modifier) { SetNo(row.setNo, sub) }
        // Повторы — без единицы, как в поле рядом
        Was(short(type, row.last(previous)?.values).removeSuffix(" повт"), big)
        val height = if (big) 48.dp else 40.dp
        val digits = if (big) 20.sp else 17.sp
        val key = rowKey(item, row.setNo)
        when (type) {
            RecordType.WEIGHT_REPS -> {
                ValueField("$key-w", height, digits, v.weight, true, kg) { x -> edit { copy(weight = x?.let(::roundWeight)) } }
                ValueField("$key-r", height, digits, v.reps?.toDouble(), false, "повт") { x -> edit { copy(reps = x?.toInt()) } }
            }
            RecordType.REPS -> {
                ValueField("$key-x", height, digits, v.extraWeight, true, "+кг", "+") { x -> edit { copy(extraWeight = x?.let(::roundWeight)) } }
                ValueField("$key-r", height, digits, v.reps?.toDouble(), false, "повт") { x -> edit { copy(reps = x?.toInt()) } }
            }
            RecordType.TIME -> SecondsField("$key-s", height, digits, v.seconds) { x -> edit { copy(seconds = x) } }
            RecordType.WEIGHT_TIME -> {
                ValueField("$key-w", height, digits, v.weight, true, kg) { x -> edit { copy(weight = x?.let(::roundWeight)) } }
                SecondsField("$key-s", height, digits, v.seconds) { x -> edit { copy(seconds = x) } }
            }
        }
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End)) {
            Rating.entries.forEach { r -> RateBtn(r, row.done && row.fact?.rating == r, height) { onRate(row, r) } }
        }
    }
}

/** Что было в прошлый раз — на месте первого поля, но без рамки. */
@Composable
private fun Was(text: String, big: Boolean) {
    val size = when {
        text.length <= 5 -> if (big) 15.sp else 14.sp
        text.length <= 7 -> 12.sp
        else -> 10.sp
    }
    Column(Modifier.width(WasW), horizontalAlignment = Alignment.CenterHorizontally) {
        Txt(text, ts(size, C.Muted, FontWeight.Medium), maxLines = 1)
        Txt("было", T.unit)
    }
}

/** Длинное число («102,5», «12:30») мельче — иначе не влезет в колонку. */
private fun fieldStyle(size: TextUnit, length: Int) = ts(if (length > 4) minOf(size.value, 15f).sp else size, weight = FontWeight.SemiBold)

/** Поле значения: текст живёт в поле, пока набирается («12,»), в сессию уходит число. */
@Composable
private fun ValueField(id: String, height: Dp, digits: TextUnit, value: Double?, decimal: Boolean, unit: String, placeholder: String = "", onValue: (Double?) -> Unit) {
    var text by remember(id) { mutableStateOf(value?.let(::num).orEmpty()) }
    LaunchedEffect(value) { if (parseNum(text) != value) text = value?.let(::num).orEmpty() }
    NumField(
        text,
        { t ->
            text = t
            val x = parseNum(t)
            if (t.isEmpty() || x != null) onValue(x)
        },
        Modifier.size(FieldW, height),
        decimal,
        placeholder,
        fieldStyle(digits, text.length),
        unit = unit,
    )
}

/** Время: набор «как на микроволновке» — `130` → `1:30`. */
@Composable
private fun SecondsField(id: String, height: Dp, digits: TextUnit, value: Int?, onValue: (Int?) -> Unit) =
    TimeField(id, value, onValue, Modifier.size(FieldW, height), fieldStyle(digits, value?.let(TimeInput::clock)?.length ?: 0), unit = "мин")

/** Кнопка оценки пиктограммой: невыбранная — приглушённая в оттенке своего цвета, выбранная — залита им. */
@Composable
private fun RowScope.RateBtn(r: Rating, on: Boolean, height: Dp, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val base = if (on) r.color() else r.dim()
    Box(
        Modifier.weight(1f).widthIn(max = 72.dp).height(height)
            .tactile(if (pressed) lerp(base, r.light(), 0.38f) else base, source = source, onClick = onClick)
            .semantics { contentDescription = r.label() },
        contentAlignment = Alignment.Center,
    ) {
        Ico(r.icon(), if (height > 40.dp) 23.dp else 20.dp, if (on) r.onColor() else r.light(), stroke = 2.6f)
    }
}

/** «+ упражнение», «+ круг»: редкое действие — текстом, без рамки. */
@Composable
internal fun AddButton(label: String, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(Round.S)).tap(onClick).padding(10.dp),
        contentAlignment = Alignment.Center,
    ) { Txt(label, ts(14.sp, C.Muted), align = TextAlign.Center) }
}
