package train.app

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Звуки таймера и секундомера: записи [Signal], общие с PWA. */
internal object Sound {
    private const val RATE = Signal.RATE

    private val clips = mutableMapOf<String, ShortArray>()

    fun play(name: String) {
        runCatching { clips.getOrPut(name) { load(name) } }.onSuccess { play(it) }
    }

    /** WAV из ресурсов: после заголовка в 44 байта — готовые сэмплы. */
    private fun load(clip: String): ShortArray {
        val bytes = checkNotNull(Sound::class.java.getResourceAsStream("/signal/$clip.wav")) { "нет записи $clip" }.use { it.readBytes() }
        val samples = ByteBuffer.wrap(bytes, 44, bytes.size - 44).slice().order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        return ShortArray(samples.remaining()).also(samples::get)
    }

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
}
