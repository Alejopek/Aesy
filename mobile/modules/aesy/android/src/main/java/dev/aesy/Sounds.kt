package dev.aesy

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/** Los sonidos de la interfaz: los arma `sound/` al compilar y van en `assets/aesy`. Con el teléfono en silencio no suenan. */
class Sounds(private val context: Context) {
    private val loaded = HashMap<String, Int>()
    private val ready = ConcurrentHashMap.newKeySet<Int>()
    private val pool = SoundPool.Builder()
        .setMaxStreams(4)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build(),
        )
        .build()

    init {
        // La primera vez suena al terminar de cargarse.
        pool.setOnLoadCompleteListener { pool, id, status ->
            if (status == 0) {
                ready.add(id)
                pool.play(id, 1f, 1f, 0, 0, 1f)
            }
        }
    }

    @Synchronized
    fun play(name: String) {
        if (name.length !in 1..16 || name.any { it !in 'a'..'z' }) return
        val id = loaded[name]
        if (id == null) {
            try {
                context.assets.openFd("aesy/$name.wav").use { loaded[name] = pool.load(it, 1) }
            } catch (_: IOException) {}
        } else if (id in ready) pool.play(id, 1f, 1f, 0, 0, 1f)
    }

    fun release() = pool.release()
}
