package train.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.time.Instant
import kotlinx.coroutines.delay
import train.core.BlockPasses

/**
 * Кнопки плеера, который играет в фоне. «Играть / пауза» — по тому, звучит ли музыка: проверяем
 * каждую секунду ([now]) и чаще сразу после нажатия — плееру нужно мгновение, чтобы ответить.
 */
@Composable
internal fun Player(now: Instant) {
    var playing by remember { mutableStateOf(musicPlaying()) }
    var pressed by remember { mutableStateOf(0) }
    LaunchedEffect(now) { playing = musicPlaying() }
    LaunchedEffect(pressed) {
        if (pressed == 0) return@LaunchedEffect
        repeat(4) {
            delay(250)
            playing = musicPlaying()
        }
    }
    fun press(k: MediaKey) {
        mediaKey(k)
        pressed++
    }
    IconBtn(Icon.TrackPrev, { press(MediaKey.Prev) }, 40.dp, C.Muted, fill = true, iconSize = 18.dp, label = "Предыдущий трек")
    IconBtn(
        if (playing) Icon.Pause else Icon.Play, { press(MediaKey.PlayPause) }, 40.dp, C.Soft, fill = true, iconSize = 20.dp,
        label = if (playing) "Пауза музыки" else "Играть музыку",
    )
    IconBtn(Icon.TrackNext, { press(MediaKey.Next) }, 40.dp, C.Muted, fill = true, iconSize = 18.dp, label = "Следующий трек")
}

/**
 * Тонкая полоска под шапкой: часть на каждый блок, длиной по его подходам, цветом блока.
 * Сделанные подходы заливают свою часть, остаток — тёмный оттенок того же цвета.
 */
@Composable
internal fun SetsProgress(passes: List<BlockPasses>, tints: List<Tint>) {
    val parts = passes.mapIndexedNotNull { i, bp ->
        val rows = bp.items.flatMap(bp::rows)
        if (rows.isEmpty()) null else Triple(rows.size, rows.count { it.done }, tints[i])
    }
    if (parts.isEmpty()) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(C.Line))
        return
    }
    val total = parts.sumOf { it.first }
    val done = parts.sumOf { it.second }
    Row(
        Modifier.fillMaxWidth().height(3.dp).semantics { contentDescription = "Сделано $done из $total подходов" },
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        parts.forEach { (all, made, tint) ->
            Box(Modifier.weight(all.toFloat()).fillMaxHeight().background(tint.line)) {
                if (made > 0) Box(Modifier.fillMaxWidth(made.toFloat() / all).fillMaxHeight().background(tint.tint))
            }
        }
    }
}
