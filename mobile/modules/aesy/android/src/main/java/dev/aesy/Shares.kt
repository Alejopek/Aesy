package dev.aesy

import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import dev.aesy.module.R
import java.io.IOException

/** CA-2: las carpetas que la persona eligió para que las miren los otros equipos. Ningún mensaje las cambia. */
object Shares {
    private const val PREFS = "aesy_files"
    private const val KEY = "shares"
    private const val BOTH = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

    class Share(val name: String, val tree: Uri)
    class Found(val uri: Uri, val dir: Boolean)

    /**
     * Lo que ya se listó, directo por su identificador. El proveedor comprueba que siga dentro del árbol compartido. `null` si
     * esa compartida ya no está.
     */
    fun document(context: Context, share: String, id: String): Uri? =
        saved(context).firstOrNull { it.name == share }?.let { DocumentsContract.buildDocumentUriUsingTree(it.tree, id) }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun saved(context: Context): List<Share> =
        (Json.parse(prefs(context).getString(KEY, null) ?: "[]") as? JsonArray)?.items.orEmpty().mapNotNull {
            val o = it as? JsonObj ?: return@mapNotNull null
            Share(o.str("name") ?: return@mapNotNull null, Uri.parse(o.str("uri") ?: return@mapNotNull null))
        }

    private fun save(context: Context, shares: List<Share>) {
        val list = shares.map { JsonObj().put("name", it.name).put("uri", it.tree.toString()) }
        prefs(context).edit().putString(KEY, JsonArray(list.toMutableList()).toJson()).apply()
    }

    fun has(context: Context, name: String): Boolean = saved(context).any { it.name == name }

    fun trees(context: Context): Set<Uri> = saved(context).map { it.tree }.toSet()

    /** `null` si quedó compartida; si no, el texto que explica por qué no. */
    @Synchronized
    fun add(context: Context, tree: Uri): Int? {
        val shares = saved(context)
        if (shares.any { it.tree == tree }) {
            // Volver a elegirla recupera el permiso que Android hubiera retirado.
            try { context.contentResolver.takePersistableUriPermission(tree, BOTH) } catch (_: SecurityException) { return R.string.aesy_shares_bad }
            return null
        }
        if (shares.size >= FilesCore.MAX_SHARES) return R.string.aesy_shares_full
        return try {
            val id = DocumentsContract.getTreeDocumentId(tree)
            val shown = context.contentResolver.query(
                DocumentsContract.buildDocumentUriUsingTree(tree, id), arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null,
            )?.use { if (it.moveToFirst()) it.getString(0) else null }
            val name = shown?.let { FilesCore.shareName(it, shares.map(Share::name)) }
            if (id == "primary:" || name == null || !FilesCore.isOpenName(name)) return R.string.aesy_shares_bad
            context.contentResolver.takePersistableUriPermission(tree, BOTH)
            save(context, shares + Share(name, tree))
            null
        } catch (_: Exception) {
            R.string.aesy_shares_bad
        }
    }

    @Synchronized
    fun remove(context: Context, name: String): Boolean {
        val shares = saved(context)
        val gone = shares.firstOrNull { it.name == name } ?: return false
        save(context, shares - gone)
        // Si también es la de descargas, ese permiso sigue haciendo falta.
        if (gone.tree != Landing.chosen(context)) {
            try { context.contentResolver.releasePersistableUriPermission(gone.tree, BOTH) } catch (_: SecurityException) {}
        }
        return true
    }

    /** Cada una y si ahora mismo se puede leer. */
    fun list(context: Context): List<Pair<String, Boolean>> = saved(context).map { it.name to (root(context, it) != null) }

    private fun root(context: Context, share: Share): Uri? = try {
        val root = DocumentsContract.buildDocumentUriUsingTree(share.tree, DocumentsContract.getTreeDocumentId(share.tree))
        context.contentResolver.query(root, arrayOf(Document.COLUMN_MIME_TYPE), null, null, null)?.use {
            if (it.moveToFirst() && it.getString(0) == Document.MIME_TYPE_DIR) root else null
        }
    } catch (_: Exception) {
        null
    }

    /** Lo que hay en `parts`, bajando nombre por nombre y distinguiendo mayúsculas. `null` si no está o no se comparte. */
    fun find(context: Context, parts: List<String>): Found? {
        val share = saved(context).firstOrNull { it.name == parts.firstOrNull() } ?: return null
        var at = Found(root(context, share) ?: return null, true)
        for (part in parts.drop(1)) {
            if (!at.dir) return null
            val parent = at.uri
            var next: Found? = null
            children(context, parent) { row ->
                if (row.getString(1) != part) return@children true
                next = Found(DocumentsContract.buildDocumentUriUsingTree(parent, row.getString(0)), row.getString(2) == Document.MIME_TYPE_DIR)
                false
            }
            at = next ?: return null
        }
        return at
    }

    /** Lo que se puede mostrar de una carpeta, y si quedaron filas sin leer. */
    fun entries(context: Context, dir: Uri): Pair<List<FolderEntry>, Boolean> {
        val out = ArrayList<FolderEntry>()
        val more = children(context, dir) { row ->
            val name = row.getString(1)
            if (name != null && FilesCore.isOpenName(name)) {
                out.add(
                    if (row.getString(2) == Document.MIME_TYPE_DIR) FolderEntry(name, id = row.getString(0))
                    else FolderEntry(name, row.getLong(4).coerceAtLeast(0), row.getLong(5).coerceAtLeast(0), row.getString(0)),
                )
            }
            true
        }
        return out to more
    }

    /**
     * Recorre las filas que no son documentos virtuales, hasta que `each` diga que no. `true` si había más del tope.
     * shortcut: lee como mucho 5000 filas y lo de más allá no existe; con carpetas más grandes, paginar.
     */
    private fun children(context: Context, dir: Uri, each: (Cursor) -> Boolean): Boolean {
        val list = DocumentsContract.buildChildDocumentsUriUsingTree(dir, DocumentsContract.getDocumentId(dir))
        val columns = arrayOf(
            Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
            Document.COLUMN_FLAGS, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED,
        )
        val rows = context.contentResolver.query(list, columns, null, null, null) ?: throw IOException("list")
        rows.use {
            var read = 0
            while (it.moveToNext()) {
                if (read++ == FilesCore.MAX_ROWS) return true
                if (it.getInt(3) and Document.FLAG_VIRTUAL_DOCUMENT == 0 && !each(it)) break
            }
        }
        return false
    }
}
