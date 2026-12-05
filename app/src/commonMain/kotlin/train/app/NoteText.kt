package train.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Заметка плана: абзацы, короткие заголовки, списки и **жирное** выделение. */
@Composable
fun NoteText(text: String, modifier: Modifier = Modifier) {
    val lines = remember(text) { text.trim().lines().map(String::trim) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        lines.forEachIndexed { index, line ->
            when {
                line.isEmpty() -> Gap(2.dp)
                line.matches(Regex("#{1,3} .+")) -> BasicText(
                    noteInline(line.substringAfter(' ')),
                    Modifier.fillMaxWidth().padding(top = if (index == 0) 0.dp else 6.dp),
                    ts(15.sp, C.Text, FontWeight.SemiBold),
                )
                else -> {
                    val bullet = Regex("^(?:[-*•] |\\d+[.)] )").find(line)?.value
                    if (bullet == null) BasicText(noteInline(line), Modifier.fillMaxWidth(), ts(14.sp, C.Soft))
                    else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Txt(if (bullet.first().isDigit()) bullet.trim() else "•", ts(14.sp, C.Muted))
                        BasicText(noteInline(line.removePrefix(bullet)), Modifier.weight(1f), ts(14.sp, C.Soft))
                    }
                }
            }
        }
    }
}

private fun noteInline(text: String) = buildAnnotatedString {
    val bold = Regex("\\*\\*(.+?)\\*\\*")
    var start = 0
    bold.findAll(text).forEach { match ->
        append(text.substring(start, match.range.first))
        withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = C.Text)) { append(match.groupValues[1]) }
        start = match.range.last + 1
    }
    append(text.substring(start))
}
