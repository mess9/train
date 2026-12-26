package train.app

import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween

/** Длительности откликов, мс. У сцен — затяжка замка, удары итога, проблеск рекорда — свои, рядом с ними. */
object Motion {
    /** Ответ на палец: вспышка оценки, шкала отдыха, бегунок веса. */
    const val QUICK = 170

    /** Перестановка: блины на грифе, кромка нового текущего, заливка таймера. */
    const val MOVE = 240
}

/** Движение за [ms]; кто просит меньше движения ([reducedMotion]) — видит сразу конец. */
fun <T> motion(ms: Int, easing: Easing = FastOutSlowInEasing): FiniteAnimationSpec<T> =
    if (reducedMotion()) snap() else tween(ms, easing = easing)
