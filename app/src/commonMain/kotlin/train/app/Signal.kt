package train.app

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tanh
import kotlin.random.Random

/**
 * Сигнал конца отдыха и ручного таймера, он же тише — четверть минуты у секундомера: короткий звон
 * металла. Сэмплы считает общий код, поэтому PWA и APK играют одно и то же. Нижний обертон, 1600 Гц, —
 * высота тика секундомера ([stopwatchTick]): тик и звон звучат одним металлом.
 */
internal object Signal {
    const val RATE = 44100

    /** Обертон: частота, Гц; громкость; за сколько секунд стихает в тысячу раз. */
    private class Partial(val hz: Double, val level: Double, val decay: Double)

    // Близкая пара (2380 и 2386) бьётся между собой: звон дрожит, как у настоящего металла. Сила —
    // 1,6–2,4 кГц: динамик телефона играет их громче всего, и в шуме зала они слышны
    private val partials = listOf(
        Partial(1600.0, 0.6, 0.45), Partial(2380.0, 0.8, 0.4), Partial(2386.0, 0.3, 0.35), Partial(4350.0, 0.3, 0.2),
    )

    /** Конец отдыха и таймера, в полную громкость. 16 бит, моно, [RATE] Гц. */
    val pcm: ShortArray by lazy { render(peak = 0.95) }

    /** Секундомер на 15, 30, 45 и 60 с: тот же звон, тише. */
    val quarter: ShortArray by lazy { render(peak = 0.5) }

    private fun render(peak: Double, seconds: Double = 0.5): ShortArray {
        val out = DoubleArray((RATE * seconds).toInt())
        for (p in partials) {
            val step = 2 * PI * p.hz / RATE
            val fade = 0.001.pow(1 / (p.decay * RATE))
            var level = p.level
            for (i in out.indices) {
                out[i] += level * sin(step * i)
                level *= fade
            }
        }
        // Удар молоточка: шум на 10 мс
        val random = Random(7)
        val hit = RATE / 100
        for (i in 0 until hit) out[i] += (random.nextDouble() * 2 - 1) * (1.0 - i.toDouble() / hit).pow(3)
        // Мягкое ограничение поднимает звон к громкости удара, концы сведены к нулю — без щелчка
        val attack = RATE / 1000
        val tail = RATE / 10
        for (i in out.indices) {
            val edge = minOf(1.0, i.toDouble() / attack, (out.size - 1 - i).toDouble() / tail)
            out[i] = tanh(out[i] * 1.2) * edge
        }
        val loudest = out.maxOf { abs(it) }
        return ShortArray(out.size) { (out[it] / loudest * peak * Short.MAX_VALUE).toInt().toShort() }
    }
}
