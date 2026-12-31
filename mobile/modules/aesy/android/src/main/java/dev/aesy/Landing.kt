package dev.aesy

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import java.util.UUID

/**
 * La carpeta que eligió la persona para lo que llega. Android le da a Aesy permiso sobre esa sola y se lo puede sacar; la
 * carpeta también puede desaparecer con la tarjeta SD. Mientras no se pueda usar, todo va a Descargas/Aesy.
 */
object Landing {
    private const val PREFS = "aesy_files"
    private const val KEY = "folder"
    private const val NAMES = "aesy_folder_names"
    private const val MAX_OPENED = 256
    /** La carpeta y la ruta relativa que llegó, y dónde quedó. Solo se toca desde `enter`. */
    private val opened = HashMap<String, Uri>()
    private const val BOTH = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun chosen(context: Context): Uri? = prefs(context).getString(KEY, null)?.let(Uri::parse)

    /** `null`: Descargas/Aesy. */
    fun choose(context: Context, tree: Uri?) {
        if (tree != null) context.contentResolver.takePersistableUriPermission(tree, BOTH)
        prefs(context).edit().apply { if (tree == null) remove(KEY) else putString(KEY, tree.toString()) }.apply()
    }

    /** Devuelve el permiso de las que ya no se usan. Solo al arrancar: algo que esté bajando todavía lo necesita. */
    fun tidy(context: Context) {
        val resolver = context.contentResolver
        val used = Shares.trees(context) + listOfNotNull(chosen(context))
        for (old in resolver.persistedUriPermissions) {
            if (old.uri !in used) try { resolver.releasePersistableUriPermission(old.uri, BOTH) } catch (_: SecurityException) {}
        }
    }

    /** Vacío si es la de siempre. */
    fun label(context: Context): String = chosen(context)?.let { FilesCore.treeLabel(DocumentsContract.getTreeDocumentId(it)) }.orEmpty()

    /** La carpeta elegida, si ahora mismo se puede escribir en ella. */
    fun root(context: Context): Uri? {
        val tree = chosen(context) ?: return null
        val root = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        return try {
            context.contentResolver.query(root, arrayOf(Document.COLUMN_FLAGS), null, null, null)?.use {
                if (it.moveToFirst() && it.getInt(0) and Document.FLAG_DIR_SUPPORTS_CREATE != 0) root else null
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * AR-1: baja de a una carpeta por los nombres que ya pasaron por `isSafeFolder`. De a uno: dos archivos a la vez harían la
     * misma carpeta dos veces.
     * Las ya abiertas se recuerdan: listar la carpeta por cada archivo que llega a ella es cuadrático.
     */
    @Synchronized
    fun enter(context: Context, root: Uri, folder: String): Uri? {
        if (folder.isEmpty()) return root
        val key = "$root\n$folder"
        // Pudo borrarse o renombrarse: preguntar por ella sola no la lista.
        opened[key]?.let { if (isDir(context, it)) return it else opened.remove(key) }
        var at = root
        for (part in folder.split('/').filter { it.isNotEmpty() }.map(FilesCore::plainName)) {
            val inside = children(context, at)
            // Solo se anotan las renombradas, por carpeta que las contiene y nombre original.
            val given = context.getSharedPreferences(NAMES, Context.MODE_PRIVATE)
            val prefix = "$at\n"
            val taken = given.all.filterKeys { it.startsWith(prefix) && it != prefix + part }.values.filterIsInstance<String>()
            val (name, there) = FilesCore.folderSlot(part, inside.map { it.first to it.third }, given.getString(prefix + part, null), taken)
            if (name != part) given.edit().putString(prefix + part, name).apply()
            at = if (there) DocumentsContract.buildDocumentUriUsingTree(at, inside.first { it.first == name && it.third }.second)
            else create(context, at, Document.MIME_TYPE_DIR, name) ?: return null
        }
        if (opened.size >= MAX_OPENED) opened.clear()
        opened[key] = at
        return at
    }

    private fun isDir(context: Context, uri: Uri): Boolean = try {
        context.contentResolver.query(uri, arrayOf(Document.COLUMN_MIME_TYPE), null, null, null)
            ?.use { it.moveToFirst() && it.getString(0) == Document.MIME_TYPE_DIR } == true
    } catch (_: Exception) {
        false
    }

    private fun create(context: Context, parent: Uri, type: String, name: String): Uri? = DocumentsContract.createDocument(context.contentResolver, parent, type, name)

    /** AR-2: con un nombre que el otro lado no elige. `null` si después no se le va a poder poner el suyo. */
    fun reserve(context: Context, parent: Uri): Uri? {
        val part = create(context, parent, "application/octet-stream", ".aesy-${UUID.randomUUID()}.part") ?: return null
        try {
            context.contentResolver.query(part, arrayOf(Document.COLUMN_FLAGS), null, null, null)?.use {
                if (it.moveToFirst() && it.getInt(0) and Document.FLAG_SUPPORTS_RENAME != 0) return part
            }
        } catch (_: Exception) {
        }
        discard(context, part)
        return null
    }

    /**
     * Si el nombre está usado, Android le pone ` (1)`. De a uno: primero elige el nombre y después lo cambia, y dos iguales que
     * terminan juntos se pisarían.
     */
    @Synchronized
    fun settle(context: Context, part: Uri, name: String): Boolean = DocumentsContract.renameDocument(context.contentResolver, part, name) != null

    fun discard(context: Context, part: Uri) {
        try { DocumentsContract.deleteDocument(context.contentResolver, part) } catch (_: Exception) {}
    }

    /** Nombre, id y si es carpeta. Si no se puede leer no hay nada: crear falla o numera Android. */
    private fun children(context: Context, parent: Uri): List<Triple<String, String, Boolean>> {
        val list = DocumentsContract.buildChildDocumentsUriUsingTree(parent, DocumentsContract.getDocumentId(parent))
        val out = ArrayList<Triple<String, String, Boolean>>()
        context.contentResolver.query(list, arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE), null, null, null)?.use {
            while (it.moveToNext()) out.add(Triple(it.getString(1) ?: continue, it.getString(0), it.getString(2) == Document.MIME_TYPE_DIR))
        }
        return out
    }
}
