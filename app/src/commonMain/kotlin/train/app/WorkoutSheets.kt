package train.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.time.Clock
import train.core.BlockPasses
import train.core.Exercise
import train.core.LayoutBlock
import train.core.LayoutItem
import train.core.RecordType
import train.core.SetFact
import train.core.SetRow
import train.core.addSet
import train.core.dislike
import train.core.itemComment
import train.core.like
import train.core.removeItem
import train.core.removeSet
import train.core.setRecordType
import train.core.values

@Composable
private fun MenuItem(label: String, color: Color = C.Text, icon: Icon? = null, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().tap(onClick)) {
        Row(Modifier.padding(horizontal = 4.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            if (icon != null) Ico(icon, 20.dp, if (color == C.Text) C.Muted else color)
            Txt(label, ts(weight = FontWeight.Medium, color = color))
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(C.Line))
    }
}

@Composable
internal fun MenuSheet(
    app: AppState,
    b: LayoutBlock,
    item: LayoutItem,
    expanded: Boolean,
    onClose: (WSheet?) -> Unit,
    onReorder: () -> Unit,
    onExpand: (Boolean) -> Unit,
) {
    val ex = app.exercise(item.exerciseId)
    val rows = app.session?.let { BlockPasses(b, it.sets).rows(item) }.orEmpty()
    val complete = rows.isNotEmpty() && rows.all { it.done }
    fun toggleLike() {
        likeHaptic(!item.liked)
        app.act { like(b.id, item.id, !item.liked) }
        onClose(null)
    }
    fun toggleDislike() {
        likeHaptic(!item.disliked)
        app.act { dislike(b.id, item.id, !item.disliked) }
        onClose(null)
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Txt(ex?.nameRu ?: "Упражнение", ts(17.sp, weight = FontWeight.Bold), Modifier.weight(1f))
        // Сердечко и дизлайк — сразу в шапке меню: одно касание, и лист закрывается
        IconBtn(Icon.Dislike, ::toggleDislike, 40.dp, if (item.disliked) C.Dislike else C.Muted, fill = item.disliked,
            label = if (item.disliked) "Убрать дизлайк" else "Поставить дизлайк")
        IconBtn(Icon.Heart, ::toggleLike, 40.dp, if (item.liked) C.Heart else C.Muted, fill = item.liked,
            label = if (item.liked) "Убрать сердечко" else "Поставить сердечко")
    }
    Column {
        if (complete || expanded) {
            MenuItem(if (expanded) "Свернуть подходы" else "Открыть подходы — изменить", icon = if (expanded) Icon.Up else Icon.Down) {
                onExpand(!expanded)
                onClose(null)
            }
        }
        // Сердечко и дизлайк — только в шапке, экран упражнения — по картинке в карточке
        MenuItem(if (item.comment == null) "Заметка к упражнению…" else "Изменить заметку…", icon = Icon.Note) { onClose(WSheet.Comment(b.id, item.id)) }
        MenuItem("Заменить упражнение", icon = Icon.Swap) { onClose(WSheet.Add(b.id, item.id)) }
        MenuItem("Добавить подход", icon = Icon.Plus) {
            app.act { addSet(b.id, item.id) }
            onExpand(true)
            onClose(null)
        }
        // Один пункт на любой подход: два («убрать невыполненный» и «удалить выполненный…») путали —
        // лишний сделанный подход искали в первом и не находили
        if (rows.isNotEmpty()) {
            MenuItem("Удалить подход…", icon = Icon.Minus) { onClose(WSheet.RemoveSet(b.id, item.id)) }
        }
        when (item.recordType) {
            RecordType.REPS -> MenuItem("Записывать временем вместо повторов", icon = Icon.Clock) {
                app.act { setRecordType(b.id, item.id, RecordType.TIME) }
                onClose(null)
            }
            RecordType.TIME -> MenuItem("Записывать повторами вместо времени", icon = Icon.Layers) {
                app.act { setRecordType(b.id, item.id, RecordType.REPS) }
                onClose(null)
            }
            else -> {}
        }
        MenuItem("Изменить порядок", icon = Icon.Reorder, onClick = onReorder)
        MenuItem("Убрать из тренировки", C.Danger, Icon.Trash) {
            app.act { removeItem(b.id, item.id) }
            onClose(null)
        }
    }
}

/** Заметка к упражнению для агента: что заметил — техника, ощущения, что поменять. */
@Composable
internal fun CommentSheet(app: AppState, b: LayoutBlock, item: LayoutItem, onDone: () -> Unit) {
    var text by remember(item.id) { mutableStateOf(item.comment.orEmpty()) }
    Txt("Заметка к упражнению", ts(17.sp, weight = FontWeight.Bold))
    Txt(app.exercise(item.exerciseId)?.nameRu ?: "Упражнение", T.meta)
    TextArea(text, { text = it }, "Техника, ощущения, что поменять — прочитает агент")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (item.comment != null) {
            Btn("Удалить", {
                app.act { itemComment(b.id, item.id, "") }
                onDone()
            }, Modifier.weight(1f), Kind.Ghost)
        }
        Btn("Сохранить", {
            app.act { itemComment(b.id, item.id, text) }
            onDone()
        }, Modifier.weight(1f))
    }
}

/** Выбор подхода для удаления — любого: сделанного, несделанного, планового или лишнего. */
@Composable
internal fun RemoveSetSheet(app: AppState, b: LayoutBlock, item: LayoutItem, rows: List<SetRow>, onDone: () -> Unit) {
    val ex = app.exercise(item.exerciseId)
    Txt("Удалить подход", ts(17.sp, weight = FontWeight.Bold))
    Txt("${ex?.nameRu ?: "Упражнение"} · лишний исчезнет, плановый в разборе станет пропущенным", ts(14.sp, C.Soft))
    Column {
        rows.forEach { row ->
            val f = row.fact?.takeIf { row.done }
            val label = listOfNotNull(
                "Подход ${row.setNo}",
                if (f != null) short(f.recordType, f.values, ex?.implements ?: 1) else "не сделан",
                f?.rating?.label(),
                f?.doneAt?.clock(),
                "лишний".takeIf { row.target == null },
            ).joinToString(" · ")
            MenuItem(label, C.Danger) {
                removeRow(app, b, item, row.setNo)
                onDone()
            }
        }
    }
}

internal fun removeRow(app: AppState, b: LayoutBlock, item: LayoutItem, setNo: Int) {
    app.act { removeSet(b.id, item.id, setNo) }
    if (app.justRated == item.id to setNo) app.justRated = null
}

/** Под открытым для правки сделанным подходом: удалить его — там, где его и ищут. */
@Composable
internal fun RemoveRowLink(setNo: Int, onClick: () -> Unit) {
    Row(
        Modifier.padding(start = 2.dp, bottom = 4.dp).clip(RoundedCornerShape(8.dp)).tap(onClick).padding(horizontal = 6.dp, vertical = 6.dp)
            .semantics { contentDescription = "Удалить подход $setNo" },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Ico(Icon.Trash, 14.dp, C.Danger)
        Txt("Удалить подход $setNo", ts(13.sp, C.Danger, FontWeight.SemiBold))
    }
}

/**
 * Выбор упражнения из справочника: сначала недавние. Поле — первым в листе, лист — над экранной
 * клавиатурой (Main.kt поднимает весь экран на её высоту): результаты видны, пока набираешь.
 */
@Composable
internal fun AddSheet(app: AppState, title: String, onPick: (Exercise, List<SetFact>) -> Unit) {
    var q by remember { mutableStateOf("") }
    val lastSets = app.cache.lastSets
    Txt(title, ts(17.sp, weight = FontWeight.Bold))
    TextArea(q, { q = it }, "Поиск по справочнику", singleLine = true, minHeight = 46.dp)
    val query = q.trim().lowercase()
    val list: List<Exercise> = if (query.isEmpty()) {
        val recent = lastSets.filter { it.done && !it.deleted }.groupBy { it.exerciseId }
            .mapValues { (_, v) -> v.mapNotNull { it.doneAt }.maxOrNull() }
            .entries.sortedByDescending { it.value }.map { it.key }
        recent.mapNotNull { id -> app.cache.exercises.firstOrNull { it.id == id } }.take(15)
            .ifEmpty { app.cache.exercises.take(15) }
    } else {
        app.cache.exercises.filter { query in it.nameRu.lowercase() || it.nameEn?.lowercase()?.contains(query) == true }.take(40)
    }
    Txt(if (query.isEmpty()) "НЕДАВНИЕ" else "НАЙДЕНО", T.kicker)
    if (list.isEmpty()) Txt(if (app.cache.exercises.isEmpty()) "Справочник ещё не загружен" else "Ничего не нашлось", T.meta)
    Column {
        list.forEach { ex ->
            val prev = lastSets.filter { it.exerciseId == ex.id && it.done && !it.deleted }.sortedBy { it.setNo }
            Row(
                Modifier.fillMaxWidth().tap { onPick(ex, prev) }.padding(horizontal = 4.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Thumb(app, ex, null, 36.dp)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Txt(ex.nameRu, T.strong, maxLines = 1)
                    val day = prev.firstNotNullOfOrNull { it.doneAt }
                    if (day != null) {
                        Txt("${day.date().dayMonth()} · ${prev.take(4).joinToString(", ") { short(it.recordType, it.values, ex.implements) }}", T.meta, maxLines = 1)
                    }
                }
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(C.Line))
        }
    }
}
