package pass

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.StatFs
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import java.io.File
import java.io.IOException
import java.io.OutputStream
import pass.link.FolderPlace
import pass.link.Half
import pass.link.Place
import pass.link.Saved

/** A folder chosen with Android's picker. An app cannot open it by path, only through the access the picker gives. */
class TreePlace(private val context: Context, tree: Uri, private val settings: Settings) : Place {
    private val resolver = context.contentResolver
    private val id = DocumentsContract.getTreeDocumentId(tree)
    private val root = DocumentsContract.buildDocumentUriUsingTree(tree, id)

    /** False when the folder is gone, or the access to it. */
    val works: Boolean get() = try {
        resolver.query(root, arrayOf(Document.COLUMN_DOCUMENT_ID), null, null, null)?.use { it.moveToFirst() } == true
    } catch (e: RuntimeException) { false }

    override val space: Long get() = try {
        val volume = id.substringBefore(':')
        StatFs(if (volume == "primary") Environment.getExternalStorageDirectory().path else "/storage/$volume").availableBytes
    } catch (e: IllegalArgumentException) { Long.MAX_VALUE } // Then it shows while writing.

    // A hidden folder is not listed everywhere, so its address is remembered.
    override fun tidy() {
        val left = settings.half ?: return
        try { DocumentsContract.deleteDocument(resolver, Uri.parse(left)) } catch (e: Exception) { /* It is gone already. */ }
        settings.half = null
    }

    override fun start(id: String): Half {
        tidy()
        val half = make(root, Document.MIME_TYPE_DIR, FolderPlace.HALF + id)
        settings.half = half.toString()
        return object : Half {
            private val folders = mutableMapOf("" to half)
            private val files = mutableMapOf<String, Uri>()

            private fun inside(path: String): Uri = folders.getOrPut(path) { make(inside(path.substringBeforeLast('/', "")), Document.MIME_TYPE_DIR, path.substringAfterLast('/')) }

            override fun folder(path: String) { inside(path) }

            override fun file(path: String): OutputStream {
                if (path in files || path in folders) throw IOException("$path came twice")
                // Without a type of its own, Android would add an ending to the name.
                val file = make(inside(path.substringBeforeLast('/', "")), "application/octet-stream", path.substringAfterLast('/'))
                files[path] = file
                return trying { resolver.openOutputStream(file) } ?: throw IOException("could not write $path")
            }

            override fun keep(): List<Saved> {
                val taken = names().toMutableSet()
                val all = folders.filterKeys { it.isNotEmpty() && '/' !in it }.map { Triple(it.key, it.value, true) } + files.filterKeys { '/' !in it }.map { Triple(it.key, it.value, false) }
                return all.map { (name, at, folder) ->
                    val free = FolderPlace.free(name, folder) { it in taken }
                    taken += free
                    val named = if (free == name) at else trying { DocumentsContract.renameDocument(resolver, at, free) } ?: at
                    Saved(free, (trying { DocumentsContract.moveDocument(resolver, named, half, root) } ?: throw IOException("could not move $name")).toString())
                }.also { tidy() }
            }

            override fun drop() = tidy()
        }
    }

    private fun make(parent: Uri, type: String, name: String): Uri = trying { DocumentsContract.createDocument(resolver, parent, type, name) } ?: throw IOException("could not make $name")

    private fun names(): List<String> = trying {
        resolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(root, id), arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { rows ->
            generateSequence { if (rows.moveToNext()) rows.getString(0) ?: "" else null }.toList()
        }
    }.orEmpty()

    /** What goes wrong in another app comes back as all kinds of exceptions. */
    private fun <T> trying(what: () -> T): T = try { what() } catch (e: RuntimeException) { throw IOException(e) }

    companion object {
        const val PHONE = "com.android.externalstorage.documents"

        /** "primary:Documents/From Mac" as "From Mac" */
        fun name(tree: Uri): String = DocumentsContract.getTreeDocumentId(tree).substringAfter(':').trimEnd('/').substringAfterLast('/').ifEmpty { "Storage" }
    }
}

/** What was saved, for other apps. The place is a path, or an address that starts with content: */
object Where {
    fun isPath(where: String) = !where.startsWith("content:")

    /** Something another app can read. */
    fun file(context: Context, where: String): Uri = if (isPath(where)) context.core.share(File(where)) else Uri.parse(where)

    /** A folder, for the phone's file app. */
    fun folder(where: String): Uri = if (isPath(where)) DocumentsContract.buildDocumentUri(TreePlace.PHONE, "primary:" + File(where).relativeTo(Environment.getExternalStorageDirectory()).path)
        else DocumentsContract.buildDocumentUri(TreePlace.PHONE, DocumentsContract.getDocumentId(Uri.parse(where)))

    /** The folder's name that something is in. */
    fun label(where: String?): String {
        if (where == null || isPath(where)) return "Downloads"
        return DocumentsContract.getDocumentId(Uri.parse(where)).substringAfter(':').substringBeforeLast('/', "").substringAfterLast('/').ifEmpty { "Storage" }
    }
}
