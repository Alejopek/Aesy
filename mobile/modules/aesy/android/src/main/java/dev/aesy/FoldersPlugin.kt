package dev.aesy

import android.content.Context
import android.os.SystemClock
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
        if (body.bool("stop") == true) return files.stopAsked(deviceId)
        val take = body["take"] != null
        val path = FilesCore.parts(body[if (take) "take" else "list"]) ?: return
        // Pedir archivos no lee nada todavía: cada cosa se abre cuando le toca salir.
        if (take) {
            val names = FilesCore.names(body["names"]) ?: return
            if (path.size < FilesCore.MAX_PARTS) files.enqueueAsked(deviceId, FilesCore.askedFor(path, names))
            return
        }
        if (!gate.list(deviceId, SystemClock.elapsedRealtime())) return send(deviceId, FilesCore.folderReply(path, "busy"))
        try {
            worker.execute {
                gate.listStarted(deviceId)
                try {
                    show(deviceId, path)
                } catch (_: SecurityException) {
                    fail(deviceId, path, "gone")
                } catch (_: Exception) {
                    fail(deviceId, path, "io")
                }
            }
        } catch (_: RejectedExecutionException) {
        }
    }

    override fun stop() {
        worker.shutdownNow()
    }

    private fun fail(deviceId: String, path: List<String>, why: String) {
        files.send(deviceId, FilesCore.folderReply(path, why))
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
        val out = FilesCore.folderReply(path)
        out.obj("body")?.put("entries", JsonArray(list.toMutableList()))
        if (cut || more) out.obj("body")?.put("cut", true)
        files.send(deviceId, out)
    }
}
