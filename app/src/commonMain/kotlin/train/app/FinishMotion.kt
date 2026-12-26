package train.app

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.sin
import kotlin.uuid.Uuid
import train.core.Rating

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
    val light = derivedStateOf { ((clock.value - last - 220f) / 240f).coerceIn(0f, 1f) }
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

/** Столбики итога: подходы вылетают из-за основания и бьют по нему по очереди, тяжёлый — сильнее всех. */
@Composable
internal fun FinishBars(groups: List<List<SetBar>>, motion: FinishMotion, modifier: Modifier = Modifier) {
    Spacer(modifier.drawBehind {
        var kick = 0f
        val right = eachBar(groups) { i, b, box, corner ->
            val age = motion.age(i)
            // От тяжёлого подхода основание коротко дрожит
            if (b.rating == Rating.HARD && age in 0f..KICK_MS) {
                val t = age / KICK_MS
                val shake = sin(t * 12f) * (1 - t) * 3.5.dp.toPx()
                if (abs(shake) > abs(kick)) kick = shake
            }
            strike(b, box, corner, age)
        }
        val y = size.height + 1.dp.toPx() + kick
        drawLine(C.Muted, Offset(0f, y), Offset(right, y), 1.dp.toPx())
    })
}

private const val KICK_MS = 168f

/** Столбик выезжает из-за основания, задерживается наверху и оседает на металл. */
private fun DrawScope.strike(b: SetBar, box: Rect, corner: CornerRadius, age: Float) {
    if (age <= -b.wind) return
    val force = when (b.rating) {
        Rating.EASY -> 0.25f
        Rating.HARD -> 1f
        else -> 0.55f
    }
    val w = box.width
    val h = box.height
    val t = (1f + age / b.wind).coerceIn(0f, 1f)
    val lift = minOf(force * 16.dp.toPx(), box.top + 8.dp.toPx())
    val fall = 0.51f + 0.26f * force
    val offset = when {
        t < 0.57f -> {
            val u = 1 - t / 0.57f
            (h + lift) * u * u * u - lift
        }
        t < fall -> -lift
        age < 0f -> {
            val u = (t - fall) / (1 - fall)
            lift * (u * u - 1)
        }
        age < 120f -> -force * 2.2.dp.toPx() * abs(sin(age / 120f * 6.28f)) * (1 - age / 120f)
        else -> 0f
    }
    val pos = Offset(box.left, box.top + offset)
    val visible = minOf(h, size.height - pos.y).coerceAtLeast(0f)
    val glow = if (age < 0f) 0f else force * (1 - age / 210f).coerceAtLeast(0f)
    drawRoundRect(lerp(b.color, Color.White, glow * 0.65f), pos, Size(w, visible), corner)
    if (b.cap) drawRect(C.Silver, pos, Size(w, minOf(5.dp.toPx(), visible)))
    if (glow > 0f) drawRect(Color.White.copy(alpha = glow), Offset(box.left, size.height - 2.dp.toPx()), Size(w, 2.dp.toPx()))
}
