package train.app

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin

/** Звуки таймера и секундомера: сигнал — [Signal], общий с PWA, тик — короткий синус, как в index.html. */
internal object Sound {
    private const val RATE = Signal.RATE

    private val tick by lazy { renderTick(1600) }
    private val tock by lazy { renderTick(1100) }

    fun beep() = play(Signal.pcm)

    fun stopwatchTick(high: Boolean) = play(if (high) tick else tock)

    fun stopwatchRing() = play(Signal.quarter)

    private fun play(data: ShortArray) {
        runCatching {
            val track = AudioTrack.Builder()
                // Как звук страницы у PWA — громкость медиа
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(data.size * 2)
                .build()
            track.write(data, 0, data.size)
            track.play()
            AndroidHost.main.postDelayed({ track.release() }, data.size * 1000L / RATE + 300)
        }
    }

    private fun renderTick(pitch: Int): ShortArray =
        ShortArray(RATE * 25 / 1000) { i ->
            val t = i.toDouble() / RATE
            val gain = 0.22 * (0.001 / 0.22).pow(t / 0.025)
            (sin(2 * PI * pitch * t) * gain * Short.MAX_VALUE).toInt().toShort()
        }
}
