package com.tecnopc.billar

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

// Sonidos suaves creados por codigo, sin archivos de audio
class Sonido {
    private fun crear(freq: Double, ms: Int, decay: Double): AudioTrack {
        val rate = 22050
        val data = ShortArray(rate * ms / 1000) { i ->
            val t = i.toDouble() / rate
            val fade = minOf(1.0, i / 40.0)
            (sin(2 * PI * freq * t) * exp(-t * decay) * fade * 12000).toInt().toShort()
        }
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_GAME).build())
            .setAudioFormat(AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(rate)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(data.size * 2)
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()
        track.write(data, 0, data.size)
        return track
    }

    val taco = crear(420.0, 90, 55.0)
    val bola = crear(1900.0, 45, 110.0)
    val tronera = crear(150.0, 220, 18.0)
    var activo = true

    fun tocar(track: AudioTrack, volumen: Float = 0.5f) {
        if (!activo) return
        track.stop()
        track.reloadStaticData()
        track.setVolume(volumen.coerceIn(0.05f, 0.6f))
        track.play()
    }

    fun liberar() {
        taco.release()
        bola.release()
        tronera.release()
    }
}
