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
     * shortcut: lista la carpeta por cada archivo que viene adentro de otra; si con miles se nota, recordar las ya abiertas.
     */
    @Synchronized
    fun enter(context: Context, root: Uri, folder: String): Uri? {
        var at = root
        for (part in folder.split('/').filter { it.isNotEmpty() }.map(FilesCore::plainName)) at = child(context, at, part) ?: create(context, at, Document.MIME_TYPE_DIR, part) ?: return null
        return at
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

    private fun child(context: Context, parent: Uri, name: String): Uri? {
        val list = DocumentsContract.buildChildDocumentsUriUsingTree(parent, DocumentsContract.getDocumentId(parent))
        context.contentResolver.query(list, arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE), null, null, null)?.use {
            while (it.moveToNext()) {
                if (it.getString(1).equals(name, ignoreCase = true) && it.getString(2) == Document.MIME_TYPE_DIR) return DocumentsContract.buildDocumentUriUsingTree(parent, it.getString(0))
            }
        }
        return null
    }
}
