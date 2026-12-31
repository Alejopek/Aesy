package dev.aesy

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast

/** Abre la pantalla de Android de cada permiso, la de elegir carpeta o la página de versiones. Nunca cambia un ajuste por su cuenta. */
class AccessActivity : Activity() {
    private val self get() = Uri.parse("package:$packageName")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return
        when (intent.getStringExtra("what")) {
            "notifications" -> open(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            "battery" -> open(
                // Ya dado, el pedido se cierra solo sin mostrar nada.
                if (getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)) Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                else Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, self),
            )
            "autostart" -> open(Intent().setClassName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"))
            "app" -> open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, self))
            "post" -> askToPost()
            "folder" -> pickFolder(DOWNLOADS)
            "share_folder" -> pickFolder(SHARE)
            "release" -> open(Intent(Intent.ACTION_VIEW, Uri.parse(RELEASES)), otherwise = null)
            else -> finish()
        }
    }

    private fun pickFolder(request: Int) {
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).putExtra(Intent.EXTRA_LOCAL_ONLY, true), request)
        } catch (_: Exception) {
            finish()
        }
    }

    /** Se prueba y listo: preguntar antes si existe contesta que no, por la visibilidad de paquetes de Android 11. */
    private fun open(target: Intent, otherwise: Intent? = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, self)) {
        for (candidate in listOfNotNull(target, otherwise)) {
            try {
                startActivity(candidate)
                break
            } catch (_: Exception) {
            }
        }
        finish()
    }

    private fun askToPost() {
        val name = Manifest.permission.POST_NOTIFICATIONS
        val prefs = getSharedPreferences("aesy_access", MODE_PRIVATE)
        val denied = prefs.getBoolean("post_requested", false) && !shouldShowRequestPermissionRationale(name)
        if (Build.VERSION.SDK_INT < 33 || denied || checkSelfPermission(name) == PackageManager.PERMISSION_GRANTED) {
            open(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
            return
        }
        prefs.edit().putBoolean("post_requested", true).apply()
        requestPermissions(arrayOf(name), 1)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        val tree = data?.data
        if (resultCode == RESULT_OK && tree != null) {
            if (requestCode == SHARE) Shares.add(this, tree)?.let { Toast.makeText(this, it, Toast.LENGTH_LONG).show() }
            else try { Landing.choose(this, tree) } catch (_: SecurityException) {}
        }
        finish()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) = finish()

    companion object {
        private const val DOWNLOADS = 1
        private const val SHARE = 2
        /** La misma que `RELEASES` en `model/`. */
        const val RELEASES = "https://github.com/Alejopek/Aesy/releases/latest"
    }
}
