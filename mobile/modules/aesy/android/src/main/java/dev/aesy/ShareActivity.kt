package dev.aesy

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.res.AssetFileDescriptor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.widget.Toast
import dev.aesy.module.R
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/** Abre los archivos fuera del hilo de la interfaz y antes de cerrarse: el permiso para leerlos dura lo que la actividad. */
abstract class SendActivity : Activity() {
    protected companion object {
        const val MAX_ITEMS = 1000
    }

    private val handedOff = AtomicBoolean(false)
    @Volatile private var pendingDescriptors: List<AssetFileDescriptor> = emptyList()

    protected fun leave(message: Int) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
        finish()
    }

    protected fun openAndQueue(svc: AesyService, deviceId: String, uris: List<Uri>, into: List<String>? = null) {
        Thread({
            val opened = mutableListOf<FilesPlugin.OpenedShare>()
            try {
                for (uri in uris) {
                    if (isFinishing || isDestroyed) throw IOException("share activity ended")
                    val descriptor = contentResolver.openAssetFileDescriptor(uri, "r") ?: throw IOException("open failed")
                    try {
                        val meta = queryMeta(uri, descriptor)
                        opened.add(FilesPlugin.OpenedShare(descriptor, meta.first, meta.second, meta.third, into))
                        pendingDescriptors = opened.map { it.descriptor }
                    } catch (t: Throwable) {
                        descriptor.close()
                        throw t
                    }
                }
                pendingDescriptors = opened.map { it.descriptor }
                svc.sendOpenedFiles(deviceId, opened)?.let { throw TransferException(it) }
                handedOff.set(true)
                pendingDescriptors = emptyList()
                runOnUiThread { finish() }
            } catch (e: Exception) {
                for (file in opened) try { file.descriptor.close() } catch (_: IOException) {}
                pendingDescriptors = emptyList()
                val message = when ((e as? TransferException)?.why) {
                    "offline" -> R.string.aesy_share_no_device
                    "denied" -> R.string.aesy_share_off
                    else -> R.string.aesy_share_unreadable
                }
                runOnUiThread { leave(message) }
            }
        }, "aesy-share-open").apply { isDaemon = true; start() }
    }

    private fun queryMeta(uri: Uri, descriptor: AssetFileDescriptor): Triple<String, Long?, Long?> {
        var name = uri.lastPathSegment?.substringAfterLast('/')?.ifBlank { null } ?: "archivo"
        var size: Long? = descriptor.length.takeIf { it >= 0 }
        var modified: Long? = null
        try {
            contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE, MediaStore.MediaColumns.DATE_MODIFIED),
                null, null, null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameCol = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeCol = cursor.getColumnIndex(OpenableColumns.SIZE)
                    val dateCol = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED)
                    if (nameCol >= 0 && !cursor.isNull(nameCol)) name = cursor.getString(nameCol).ifBlank { name }
                    if (size == null && sizeCol >= 0 && !cursor.isNull(sizeCol)) size = cursor.getLong(sizeCol).takeIf { it >= 0 }
                    if (dateCol >= 0 && !cursor.isNull(dateCol)) modified = cursor.getLong(dateCol).takeIf { it > 0 }?.times(1000L)
                }
            }
        } catch (_: Exception) {}
        return Triple(name, size, modified)
    }

    override fun onDestroy() {
        if (!handedOff.get()) for (descriptor in pendingDescriptors) try { descriptor.close() } catch (_: IOException) {}
        super.onDestroy()
    }
}

class ShareActivity : SendActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val svc = AesyService.active
        val devices = svc?.onlinePairedDevices().orEmpty()
        if (svc == null || devices.isEmpty()) {
            Toast.makeText(this, getString(R.string.aesy_share_no_device), Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        val uris = collectUris(intent)
        val text = intent.getStringExtra(Intent.EXTRA_TEXT)
        if (uris.size > MAX_ITEMS) {
            Toast.makeText(this, getString(R.string.aesy_share_too_many), Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        if (uris.isEmpty() && text.isNullOrBlank()) {
            finish()
            return
        }

        if (devices.size == 1) {
            dispatch(svc, devices[0].first, uris, text)
            return
        }

        val labels = devices.map { it.second }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(R.string.aesy_share_choose_device)
            .setItems(labels) { _, which ->
                dispatch(svc, devices[which].first, uris, text)
            }
            .setOnCancelListener { finish() }
            .show()
    }

    private fun dispatch(svc: AesyService, deviceId: String, uris: List<Uri>, text: String?) {
        if (uris.isNotEmpty()) {
            openAndQueue(svc, deviceId, uris)
        } else if (!text.isNullOrBlank()) {
            val body = if (FilesCore.isWebUrl(text.trim())) {
                JsonObj().put("url", text.trim())
            } else {
                JsonObj().put("text", text)
            }
            val pkt = JsonObj().put("type", "kdeconnect.share.request").put("body", body)
            if (svc.sendPacket(deviceId, pkt)) finish() else leave(R.string.aesy_share_off)
        }
    }

    @Suppress("DEPRECATION")
    private fun collectUris(intent: Intent): List<Uri> {
        val raw = mutableListOf<Uri>()
        when (intent.action) {
            Intent.ACTION_SEND -> {
                val u = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
                if (u != null) raw.add(u)
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val list = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
                }
                if (list != null) raw.addAll(list)
            }
        }
        val ownAuthorityPrefix = packageName
        return raw.filter { uri ->
            val scheme = uri.scheme?.lowercase()
            val auth = uri.authority.orEmpty()
            scheme == "content" && !auth.startsWith(ownAuthorityPrefix)
        }
    }
}
