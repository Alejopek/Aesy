package dev.aesy

import android.content.Intent
import android.net.Uri
import android.os.Bundle

/** El selector de archivos del sistema, para mandar al equipo que se eligió en la app. */
class PickActivity : SendActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Al girar la pantalla el selector sigue abierto y contesta a la actividad nueva.
        if (savedInstanceState != null) return
        val pick = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(pick, 1)
        } catch (_: Exception) {
            finish()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        val uris = LinkedHashSet<Uri>()
        if (resultCode == RESULT_OK) {
            data?.data?.let(uris::add)
            data?.clipData?.let { clip -> for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let(uris::add) }
        }
        val id = intent.getStringExtra("id")
        val svc = AesyService.active
        when {
            uris.isEmpty() || id == null -> finish()
            uris.size > MAX_ITEMS -> leave(dev.aesy.module.R.string.aesy_share_too_many)
            svc == null -> leave(dev.aesy.module.R.string.aesy_share_no_device)
            else -> openAndQueue(svc, id, uris.toList(), intent.getStringArrayListExtra("into"))
        }
    }
}
