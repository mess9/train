package train.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import train.core.Rating
import train.core.RecordType
import train.core.SetValues
import train.core.TimeInput

// Строка подхода колонками «кг / повт» и точка оценки справа — в истории; номер и подпись — и на тренировке

/** Ширина колонок: значение в истории, поле ввода и «было» на тренировке, номер подхода. */
val CellW = 50.dp
val FieldW = 52.dp
val WasW = 46.dp
val NoW = 24.dp

/** Колонки подхода по типу записи: (значение, единица). Пустое значение — «—». */
fun cells(type: RecordType, v: SetValues, implements: Int = 1): List<Pair<String, String>> {
    fun n(x: Double?) = x?.let(::num) ?: "—"
    return when (type) {
        RecordType.WEIGHT_REPS -> listOf(n(v.weight) to kgUnit(implements), (v.reps?.toString() ?: "—") to "повт")
        RecordType.REPS -> listOfNotNull(v.extraWeight?.let { "+" + num(it) to "кг" }, (v.reps?.toString() ?: "—") to "повт")
        RecordType.TIME -> listOf((v.seconds?.let(TimeInput::clock) ?: "—") to "мин")
        RecordType.WEIGHT_TIME -> listOf(n(v.weight) to kgUnit(implements), (v.seconds?.let(TimeInput::clock) ?: "—") to "мин")
    }
}

/** Ячейка значения с единицей мелко под ним. */
@Composable
private fun Cell(value: String, unit: String) {
    Column(Modifier.width(CellW), horizontalAlignment = Alignment.CenterHorizontally) {
        Txt(value, ts(15.sp, weight = FontWeight.SemiBold), align = TextAlign.Center, maxLines = 1)
        Txt(unit, ts(9.sp, C.Faint, FontWeight.Medium).copy(lineHeight = 10.sp), align = TextAlign.Center)
    }
}

/** Номер подхода и подпись под ним мелко: время отметки, «доп». */
@Composable
fun SetNo(no: Int, sub: String?, color: Color = C.Text) {
    Column(Modifier.width(NoW), horizontalAlignment = Alignment.CenterHorizontally) {
        Txt(no.toString(), ts(14.sp, color, FontWeight.Bold))
        if (sub != null) Txt(sub, ts(9.sp, C.Faint).copy(lineHeight = 10.sp), maxLines = 1)
    }
}

/**
 * Подход для озвучки целиком. Задаётся и после потери рекорда: браузерный мост иначе удерживает
 * старый aria-label от удалённой плашки.
 */
internal fun setDescription(no: Int, type: RecordType, values: SetValues, rating: Rating?, implements: Int, record: Boolean) =
    (if (record) "Рекорд подхода $no" else "Подход $no") + ": " + short(type, values, implements) +
        (rating?.let { ", ${it.label().lowercase()}" } ?: "")

/** Подход в разборе одной строкой: № · значения колонками · оценка словом и точкой. */
@Composable
fun DoneSetLine(
    no: Int,
    sub: String?,
    type: RecordType,
    values: SetValues,
    rating: Rating?,
    modifier: Modifier = Modifier,
    implements: Int = 1,
) {
    Row(
        modifier.semantics { contentDescription = setDescription(no, type, values, rating, implements, record = false) }
            .fillMaxWidth().padding(horizontal = 4.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        SetNo(no, sub)
        cells(type, values, implements).forEach { (v, u) -> Cell(v, u) }
        Box(Modifier.weight(1f))
        if (rating != null) Txt(rating.label().lowercase(), ts(11.sp, C.Muted))
        RateDot(rating)
        Box(Modifier.width(6.dp))
    }
}
