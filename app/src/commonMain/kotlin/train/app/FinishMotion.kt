package train.app

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import train.core.Rating
import kotlin.uuid.Uuid

/** Паузы между ударами сжимаются для длинных тренировок. */
internal class FinishMotion(groups: List<List<SetBar>>, play: Boolean) {
    private val hits = buildList {
        var time = 0f
        groups.forEach { group ->
            group.forEachIndexed { index, bar ->
                if (isNotEmpty()) time += when (bar.rating) {
                    Rating.HARD -> 192f
                    Rating.EASY -> 43f
                    else -> 67f
                } + if (index == 0) 34f else 0f
                add(time)
            }
        }
    }
    private val scale = 2100f / (hits.lastOrNull() ?: 0f).coerceAtLeast(2100f)
    private val start = groups.firstOrNull()?.firstOrNull()?.wind ?: 0f
    val last = start + (hits.lastOrNull() ?: 0f) * scale
    val end = last + 220f + 240f
    val clock = Animatable(if (play) 0f else end)
    fun age(index: Int) = clock.value - start - (hits.getOrNull(index) ?: 0f) * scale
    val check get() = ((clock.value - last - 45f) / 210f).coerceIn(0f, 1f)
    val light = androidx.compose.runtime.derivedStateOf { ((clock.value - last - 220f) / 240f).coerceIn(0f, 1f) }
}

internal val SetBar.wind get() = when (rating) {
    Rating.EASY -> 115f
    Rating.HARD -> 375f
    else -> 185f
}

@Composable
internal fun rememberFinishMotion(app: AppState, id: Uuid, groups: List<List<SetBar>>): FinishMotion {
    val fresh = remember(id) { app.pendingFinish == id }
    val motion = remember(id) { FinishMotion(groups, fresh && !reducedMotion()) }
    LaunchedEffect(id) {
        if (!fresh) return@LaunchedEffect
        app.pendingFinish = null
        var signalled = false
        fun signal() {
            if (!signalled && pageVisible()) haptic(Haptic.Finish)
            signalled = true
        }
        if (motion.clock.value < motion.end) {
            motion.clock.animateTo(motion.end, tween(motion.end.toInt(), easing = LinearEasing)) {
                if (value >= motion.last + 65f) signal()
            }
        }
        if (!signalled) signal()
    }
    return motion
}
