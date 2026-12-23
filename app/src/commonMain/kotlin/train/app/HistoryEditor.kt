package train.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlin.uuid.Uuid
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import train.client.ApiException
import train.client.PutResult
import train.core.SetFact
import train.core.SyncPut
import train.core.Workout
import train.core.WorkoutDetail
import train.core.newId

/** Одна правка — один PUT с версией показанной записи. Конфликт не повторяем автоматически. */
@Composable
internal fun HistoryEditor(app: AppState, id: Uuid, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    var detail by remember(id) { mutableStateOf<WorkoutDetail?>(null) }
    var selected by remember(id) { mutableStateOf<SetFact?>(null) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val key = remember { app.key }
    LaunchedEffect(id) {
        try {
            detail = app.api.workout(id)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            error = "Не удалось загрузить тренировку. Проверь связь и открой редактор заново."
        }
    }

    Sheet(close, dismissEnabled = !saving) {
        Txt("Изменить тренировку", T.h1)
        val d = detail
        if (d == null) {
            Txt(error ?: "Загружаю…", T.meta)
            return@Sheet
        }
        val w = d.workout
        if (w.active || w.deleted || app.unsent(id) || app.session?.workout?.id == id || app.key != key) {
            Txt("Можно менять только завершённую и отправленную тренировку.", T.meta)
            return@Sheet
        }
        if (w.device != null && w.device != app.deviceId) {
            Txt("Открой редактор на устройстве, где завершил тренировку.", T.meta)
            return@Sheet
        }

        fun submit(action: suspend () -> PutResult<*>) {
            if (saving) return
            saving = true
            error = null
            scope.launch {
                try {
                    val result = action()
                    if (app.key != key) return@launch
                    val latest = when (result) {
                        is PutResult.Accepted -> result.record
                        is PutResult.Conflict -> result.current
                    }
                    app.afterHistoryEdit(latest as? Workout ?: w)
                    if (result is PutResult.Accepted) close()
                    else error = "Запись уже изменена. Открой редактор заново, чтобы увидеть новую версию."
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    error = if (e is ApiException && e.status == 423) "Тренировка закреплена за другим устройством."
                        else "Сохранение не подтверждено. Проверь связь и открой редактор заново."
                } finally {
                    saving = false
                }
            }
        }

        error?.let { Txt(it, T.meta) }
        val row = selected
        var comment by remember { mutableStateOf(w.comment.orEmpty()) }
        if (row == null) {
            TextArea(comment, { comment = it }, "Комментарий к тренировке")
            val changed = if (comment == w.comment.orEmpty()) w else w.copy(comment = comment.trim().ifEmpty { null })
            Btn("Сохранить комментарий", {
                submit { app.api.putWorkout(SyncPut(changed, w.rev, newId())) }
            }, enabled = !saving && changed != w)
            if (changed != w) Txt("Сначала сохрани комментарий или верни исходный текст.", T.meta)
            Section("Выполненные подходы")
            for (fact in d.sets.filter { it.done && !it.deleted }.sortedBy { it.doneAt }) {
                val name = app.exercise(fact.exerciseId)?.nameRu ?: "Упражнение"
                val values = listOfNotNull(fact.weight?.let { num(it) + " кг" },
                    fact.extraWeight?.let { "+" + num(it) + " кг" }, fact.reps?.let { "$it повт" },
                    fact.seconds?.let { "$it с" }).joinToString(" · ")
                Btn("$name · №${fact.setNo} · $values", { selected = fact }, kind = Kind.Ghost, enabled = !saving && changed == w)
            }
        } else {
            Txt((app.exercise(row.exerciseId)?.nameRu ?: "Упражнение") + " · №" + row.setNo, T.meta)
            EditSet(row, saving) { changed ->
                submit { app.api.putSet(SyncPut(changed, row.rev, newId())) }
            }
        }
        Btn("Отмена", close, kind = Kind.Ghost, enabled = !saving)
    }
}

@Composable
private fun EditSet(row: SetFact, saving: Boolean, save: (SetFact) -> Unit) {
    val type = row.recordType
    var load by remember { mutableStateOf((if (type.usesWeight) row.weight else row.extraWeight)?.toString().orEmpty()) }
    var count by remember { mutableStateOf((if (type.usesReps) row.reps else row.seconds)?.toString().orEmpty()) }
    var note by remember { mutableStateOf(row.note.orEmpty()) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (type.usesWeight || type.usesExtraWeight) {
            NumField(load, { load = it }, Modifier.weight(1f), decimal = true, unit = if (type.usesWeight) "кг" else "+ кг")
        }
        NumField(count, { count = it }, Modifier.weight(1f), unit = if (type.usesReps) "повт" else "сек")
    }
    TextArea(note, { note = it }, "Заметка к подходу")
    val kg = load.replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 }
    val n = count.toIntOrNull()?.takeIf { it > 0 }
    val changed = row.copy(
        weight = if (type.usesWeight) kg else row.weight,
        extraWeight = if (type.usesExtraWeight) kg else row.extraWeight,
        reps = if (type.usesReps) n else row.reps,
        seconds = if (type.usesSeconds) n else row.seconds,
        note = note.trim().ifEmpty { null },
    )
    Btn("Сохранить подход", { save(changed) },
        enabled = !saving && changed != row && n != null && (kg != null || load.isEmpty() && !type.usesWeight))
}
