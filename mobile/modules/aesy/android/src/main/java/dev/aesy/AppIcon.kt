package dev.aesy

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import dev.aesy.module.R
import java.io.ByteArrayOutputStream
import java.util.Base64

/** El ícono del lanzador es un alias de la pantalla principal, uno por dibujo (`withAesy.js`). */
object AppIcon {
    private val ALL = linkedMapOf(
        "colibri" to R.drawable.aesy_launcher_colibri, "pantallas" to R.drawable.aesy_launcher_pantallas,
        "inicial" to R.drawable.aesy_launcher_inicial, "hilo" to R.drawable.aesy_launcher_hilo,
        "colibri_plano" to R.drawable.aesy_launcher_colibri_plano, "pantallas_plano" to R.drawable.aesy_launcher_pantallas_plano,
        "inicial_plano" to R.drawable.aesy_launcher_inicial_plano, "hilo_plano" to R.drawable.aesy_launcher_hilo_plano,
    )
    private const val SIDE = 144
    private const val PREFS = "aesy_icon"

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun current(context: Context): String = prefs(context).getString("id", null)?.takeIf { it in ALL } ?: ALL.keys.first()

    fun choose(context: Context, id: String): Boolean {
        if (id !in ALL) return false
        prefs(context).edit().putString("id", id).apply()
        return true
    }

    /** Recién al salir de la app: Android cierra la pantalla que se abrió desde la entrada que se apaga. */
    fun wear(context: Context) {
        val chosen = current(context)
        // Primero el nuevo: si se corta en el medio, la app no se queda sin entrada en el lanzador.
        for (id in listOf(chosen) + (ALL.keys - chosen)) {
            val alias = ComponentName(context.packageName, "dev.aesy.icon.$id")
            val state = if (id == chosen) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            val now = when (val saved = context.packageManager.getComponentEnabledSetting(alias)) {
                PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> if (id == ALL.keys.first()) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                else -> saved
            }
            if (now != state) context.packageManager.setComponentEnabledSetting(alias, state, PackageManager.DONT_KILL_APP)
        }
    }

    /** Para una notificación. Va a la pantalla y no a la entrada del lanzador, que cambia con el ícono. */
    fun open(context: Context, request: Int): PendingIntent = PendingIntent.getActivity(
        context, request, Intent(Intent.ACTION_MAIN).setClassName(context, "dev.aesy.MainActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    /** Con la forma que les da este teléfono. */
    fun pictures(context: Context) = JsonArray(ALL.mapTo(mutableListOf<JsonValue>()) { (id, drawing) ->
        val bitmap = Bitmap.createBitmap(SIDE, SIDE, Bitmap.Config.ARGB_8888)
        context.getDrawable(drawing)?.run { setBounds(0, 0, SIDE, SIDE); draw(Canvas(bitmap)) }
        val png = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        JsonObj().put("id", id).put("data", Base64.getEncoder().encodeToString(png))
    })
}
