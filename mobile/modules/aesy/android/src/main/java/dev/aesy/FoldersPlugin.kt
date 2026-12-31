package dev.aesy

import android.content.Context
import android.os.SystemClock
import android.provider.DocumentsContract
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

/** Contesta lo que otro equipo pide de las carpetas compartidas. Los permisos `files` y `browse` los revisa `core`. */
class FoldersPlugin(private val context: Context, private val files: FilesPlugin) : FeaturePlugin {
    // shortcut: un proveedor colgado frena a todos los equipos; si pasa, cancelar la consulta por tiempo.
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "aesy-folders").apply { isDaemon = true } }
    private val gate = AskGate()

    override fun onPacket(deviceId: String, packet: JsonObj, send: (String, JsonObj) -> Unit) {
        if (packet.str("type") != "aesy.folder.request") return
        val body = packet.obj("body") ?: return
        val take = body["take"] != null
        val path = FilesCore.parts(body[if (take) "take" else "list"]) ?: return
        if (take && path.size < 2) return
        val busy = { send(deviceId, reply(path).also { it.obj("body")?.put("why", "busy") }) }
        val room = if (take) gate.take(deviceId, files.askedWaiting(deviceId)) else gate.list(deviceId, SystemClock.elapsedRealtime())
        if (!room) return busy()
        try {
            worker.execute {
                if (!take) gate.listStarted(deviceId)
                try {
                    if (take) give(deviceId, path) else show(deviceId, path)
                } catch (_: SecurityException) {
                    fail(deviceId, path, "gone")
                } catch (_: Exception) {
                    fail(deviceId, path, "io")
                } finally {
                    if (take) gate.takeDone(deviceId)
                }
            }
        } catch (_: RejectedExecutionException) {
        }
    }

    override fun stop() {
        worker.shutdownNow()
    }

    private fun reply(path: List<String>): JsonObj = JsonObj()
        .put("type", "aesy.folder")
        .put("body", JsonObj().put("path", JsonArray(path.map { JsonStr(it) }.toMutableList<JsonValue>())))

    private fun fail(deviceId: String, path: List<String>, why: String) {
        files.send(deviceId, reply(path).also { it.obj("body")?.put("why", why) })
    }

    private fun show(deviceId: String, path: List<String>) {
        val (found, more) = if (path.isEmpty()) {
            Shares.list(context).filter { it.second }.map { FolderEntry(it.first) } to false
        } else {
            val dir = Shares.find(context, path)?.takeIf { it.dir } ?: return fail(deviceId, path, "gone")
            Shares.entries(context, dir.uri)
        }
        val (entries, cut) = FilesCore.arrange(found)
        val list = entries.map { e ->
            val o = JsonObj().put("name", e.name)
            e.size?.let { o.put("size", it) }
            if (e.modified > 0) o.put("modified", e.modified)
            o as JsonValue
        }
        val out = reply(path)
        out.obj("body")?.put("entries", JsonArray(list.toMutableList()))
        if (cut || more) out.obj("body")?.put("cut", true)
        files.send(deviceId, out)
    }

    private fun give(deviceId: String, path: List<String>) {
        val file = Shares.find(context, path)?.takeIf { !it.dir } ?: return fail(deviceId, path, "gone")
        val descriptor = context.contentResolver.openAssetFileDescriptor(file.uri, "r") ?: return fail(deviceId, path, "io")
        // La fecha viaja para que el archivo llegue con la suya.
        val modified = try {
            context.contentResolver.query(file.uri, arrayOf(DocumentsContract.Document.COLUMN_LAST_MODIFIED), null, null, null)
                ?.use { if (it.moveToFirst()) it.getLong(0).takeIf { at -> at > 0 } else null }
        } catch (_: Exception) {
            null
        }
        val opened = FilesPlugin.OpenedShare(descriptor, path.last(), descriptor.length.takeIf { it >= 0 }, modified)
        files.enqueueOpenedSend(deviceId, listOf(opened), asked = path.first())
    }
}
