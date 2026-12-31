package dev.aesy

import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/** Los sonidos de la interfaz: los arma `sound/` al compilar y van en `assets/aesy`. Con el teléfono en silencio no suenan.
 * Van por multimedia: el canal de los sonidos de interfaz sigue al timbre, y con el volumen en 0 seguían sonando. */
class Sounds(private val context: Context) {
    private val loaded = HashMap<String, Int>()
    private val ready = ConcurrentHashMap.newKeySet<Int>()
    private val pool = SoundPool.Builder()
        .setMaxStreams(4)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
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

    /** Multimedia no se calla sola con el teléfono en silencio, en vibración ni en «No molestar». */
    private fun hushed(): Boolean =
        context.getSystemService(AudioManager::class.java).ringerMode != AudioManager.RINGER_MODE_NORMAL ||
            context.getSystemService(NotificationManager::class.java).currentInterruptionFilter > NotificationManager.INTERRUPTION_FILTER_ALL

    @Synchronized
    fun play(name: String) {
        if (hushed()) return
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
