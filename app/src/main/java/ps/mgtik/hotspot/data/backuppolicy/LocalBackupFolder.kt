package ps.mgtik.hotspot.data.backuppolicy

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.StatFs
import android.provider.DocumentsContract
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ps.mgtik.hotspot.domain.backuppolicy.LocalFileEntry
import ps.mgtik.hotspot.domain.dbbackup.DbBackupException
import ps.mgtik.hotspot.domain.dbbackup.DbErr
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import javax.inject.Inject
import javax.inject.Singleton

/**
 * مجلد على الهاتف يختاره المستخدم (Storage Access Framework، بلا صلاحيات تخزين عامة). الصلاحية دائمة بعد [persist].
 * كل الدوال تعمل خارج الخيط الرئيسي. السعة الحرة لمجلد SAF غير متاحة عموماً فلا تُدّعى؛ الكتابة الفاشلة تُكتشف وتُبلَّغ.
 */
@Singleton
class LocalBackupFolder @Inject constructor(@ApplicationContext private val ctx: Context) {
    private val resolver get() = ctx.contentResolver

    fun persist(tree: Uri) {
        try { resolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
        catch (e: SecurityException) { /* يُكتشف لاحقاً عبر isAccessible */ }
    }

    /** اسم قابل للقراءة: «Download/Backups» من معرّف الوثيقة primary:Download/Backups. */
    fun label(treeUri: String): String = try {
        Uri.decode(DocumentsContract.getTreeDocumentId(Uri.parse(treeUri))).substringAfter(':', "").ifBlank { "/" }
    } catch (e: IllegalArgumentException) { treeUri }

    suspend fun isAccessible(treeUri: String): Boolean = withContext(Dispatchers.IO) {
        if (treeUri.isBlank()) return@withContext false
        val uri = Uri.parse(treeUri)
        val granted = resolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission && it.isWritePermission }
        granted && try { children(uri); true } catch (e: Exception) { false }
    }

    suspend fun list(treeUri: String): List<LocalFileEntry> = withContext(Dispatchers.IO) {
        try { children(Uri.parse(treeUri)) } catch (e: Exception) { throw DbBackupException(DbErr.NOT_FOUND, "local folder is not accessible: ${e.message}", cause = e) }
    }

    /** ينشئ ملفاً باسم فريد ويعيد (مرجع الوثيقة، الاسم الفعلي، تيار الكتابة). المستدعي يغلق التيار ويحذف الوثيقة عند الفشل. */
    suspend fun create(treeUri: String, desiredName: String): Triple<String, String, OutputStream> = withContext(Dispatchers.IO) {
        val tree = Uri.parse(treeUri)
        val taken = try { children(tree).map { it.name } } catch (e: Exception) { throw DbBackupException(DbErr.NOT_FOUND, "local folder is not accessible: ${e.message}", cause = e) }
        val name = ps.mgtik.hotspot.domain.backuppolicy.PolicyNames.uniqueLocal(desiredName, taken)
        val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val doc = try { DocumentsContract.createDocument(resolver, parent, "application/octet-stream", name) } catch (e: Exception) { null }
            ?: throw DbBackupException(DbErr.NO_SPACE_LOCAL, "cannot create $name in the chosen folder")
        val out = resolver.openOutputStream(doc, "w") ?: run { runCatching { DocumentsContract.deleteDocument(resolver, doc) }; throw DbBackupException(DbErr.TRANSFER, "cannot open $name for writing") }
        Triple(doc.toString(), name, out)
    }

    suspend fun delete(docUri: String): Boolean = withContext(Dispatchers.IO) {
        try { DocumentsContract.deleteDocument(resolver, Uri.parse(docUri)) } catch (e: Exception) { false }
    }

    suspend fun open(docUri: String): InputStream = withContext(Dispatchers.IO) {
        resolver.openInputStream(Uri.parse(docUri)) ?: throw DbBackupException(DbErr.NOT_FOUND, "cannot open the local copy")
    }

    /** مساحة التخزين الداخلي للتطبيق (مخزن UM المشفّر)؛ null إن تعذّرت القراءة. */
    fun deviceFreeBytes(): Long? = try { StatFs(ctx.noBackupFilesDir.path).availableBytes } catch (e: Exception) { null }

    private fun children(tree: Uri): List<LocalFileEntry> {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val cols = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED, DocumentsContract.Document.COLUMN_MIME_TYPE
        )
        val out = ArrayList<LocalFileEntry>()
        val c = resolver.query(childrenUri, cols, null, null, null) ?: throw IOException("provider returned no cursor")
        c.use {
            while (it.moveToNext()) {
                val name = it.getString(1)
                if (name == null || it.getString(4) == DocumentsContract.Document.MIME_TYPE_DIR) continue
                out += LocalFileEntry(DocumentsContract.buildDocumentUriUsingTree(tree, it.getString(0)).toString(), name, if (it.isNull(2)) 0L else it.getLong(2), if (it.isNull(3)) 0L else it.getLong(3))
            }
        }
        return out
    }
}
