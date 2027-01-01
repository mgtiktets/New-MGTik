package ps.mgtik.hotspot.domain.advertising

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

object AdText {
    /** UTF-8 صارم: صفحة بترميز آخر تُرفض بدل أن نُتلف حروفها عند إعادة الكتابة. */
    fun decodeStrict(bytes: ByteArray): String? = try {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes)).toString()
    } catch (e: CharacterCodingException) { null }
}

/**
 * AdPageEngine - عمليات الإعلان على ملف Login فوق [AdPageGateway]:
 * قفل واحد يمنع التزامن (الثاني يُرفض بـ BUSY)، قراءة حديثة قبل كل تعديل، رفض الكتابة فوق Block معدَّل خارجياً دون تأكيد،
 * نسخة أصلية تُحفظ مرة واحدة قبل أول كتابة، فحص أن الصفحة المضيفة لم تتغير، لا رفع إن لم يتغير شيء،
 * وبعد كل رفع قراءة ثانية بمقارنة البايتات؛ أي فشل يُرجع الصفحة السابقة ويتحقق من إرجاعها.
 */
class AdPageEngine(private val gw: AdPageGateway, private val backups: AdBackupStore) {
    companion object { const val MAX_PAGE_BYTES = 1_000_000 }

    data class Target(val routerKey: String, val path: String)
    data class ApplyResult(val html: String, val bodyHash: String?, val hostHash: String?, val changed: Boolean)

    private class Page(val bytes: ByteArray, val text: String)

    private val mutex = Mutex()

    suspend fun detect(t: Target, id: String, record: AdRecord?): AdDetection =
        exclusive { AdDetector.detect(load(t.path).text, record, id) }

    /** قراءة واحدة للصفحة لعدة إعلانات (بدل قراءة لكل إعلان)، مع معرّفات Blocks غير الموجودة في [items] (يتيمة/من جهاز آخر). */
    data class DetectAll(val byId: Map<String, AdDetection>, val unknownIds: List<String>)

    suspend fun detectMany(t: Target, items: List<Pair<String, AdRecord?>>): DetectAll = exclusive {
        val text = load(t.path).text
        val known = items.map { it.first }.toSet()
        DetectAll(items.associate { (id, rec) -> id to AdDetector.detect(text, rec, id) }, AdBlockCodec.listIds(text).filter { it !in known })
    }

    /** [newBody] = null يحذف الـ Block. */
    suspend fun apply(t: Target, id: String, newBody: String?, record: AdRecord?, confirmOverwriteModified: Boolean = false): ApplyResult =
        exclusive {
            val cur = load(t.path)
            val scan = AdBlockCodec.scan(cur.text, id)
            if (scan is AdBlockCodec.Scan.Found && !confirmOverwriteModified) {
                val identical = newBody != null && AdBlockCodec.bodyHash(scan.body) == AdBlockCodec.bodyHash(newBody)
                val untouched = record != null && AdDetector.detect(cur.text, record, id).status != AdInstallStatus.MODIFIED_EXTERNALLY
                if (!identical && !untouched) throw AdException(AdErr.MODIFIED_EXTERNALLY, "the advertisement block was changed outside MGTik; confirm to overwrite it")
            }
            val edit = if (newBody == null) AdBlockCodec.remove(cur.text, id) else AdBlockCodec.upsert(cur.text, id, newBody)
            val newText = when (edit) {
                is AdBlockCodec.Edit.Ok -> edit.html
                is AdBlockCodec.Edit.Refused -> throw AdException(map(edit.reason), edit.detail)
            }
            val bodyHash = newBody?.let { AdBlockCodec.bodyHash(it) }
            if (newText == cur.text) return@exclusive ApplyResult(cur.text, bodyHash, AdBlockCodec.hostHash(newText, id), false)
            if (!AdBlockCodec.safeEditCheck(cur.text, newText, id)) throw AdException(AdErr.INTERNAL, "edit would change the host page")
            ensureOriginal(t, id, cur.text)
            writeVerified(t.path, newText.toByteArray(Charsets.UTF_8), cur.bytes)
            ApplyResult(newText, bodyHash, AdBlockCodec.hostHash(newText, id), true)
        }

    /** يعيد الصفحة الأصلية المحفوظة (يكتب فوق الحالية). يعيد false إن كانت مطابقة أصلاً. */
    suspend fun restoreOriginal(t: Target, confirmed: Boolean): Boolean = exclusive {
        if (!confirmed) throw AdException(AdErr.NEEDS_CONFIRM, "restoring the original page overwrites the current page")
        val ob = backups.loadOriginal(t.routerKey) ?: throw AdException(AdErr.NO_BACKUP, "no original backup for this router")
        if (ob.path != t.path) throw AdException(AdErr.PATH_MISMATCH, "backup belongs to ${ob.path}, not ${t.path}")
        val cur = gw.read(t.path)
        if (cur.contentEquals(ob.bytes)) return@exclusive false
        writeVerified(t.path, ob.bytes, cur)
        true
    }

    // ---- داخلي ----
    private suspend fun <T> exclusive(block: suspend () -> T): T {
        if (!mutex.tryLock()) throw AdException(AdErr.BUSY, "another advertising operation is running", retryable = true)
        try { return block() } finally { mutex.unlock() }
    }

    private suspend fun load(path: String): Page {
        val bytes = gw.read(path)
        if (bytes.size > MAX_PAGE_BYTES) throw AdException(AdErr.TOO_LARGE, "login page is larger than $MAX_PAGE_BYTES bytes")
        val text = AdText.decodeStrict(bytes) ?: throw AdException(AdErr.NOT_UTF8, "login page is not valid UTF-8; MGTik will not rewrite it")
        return Page(bytes, text)
    }

    private fun ensureOriginal(t: Target, id: String, text: String) {
        if (backups.hasOriginal(t.routerKey)) return
        val host = AdBlockCodec.hostOf(text, id) ?: throw AdException(AdErr.CORRUPT_BLOCK, "cannot derive the original page")
        val ok = try { backups.saveOriginalIfAbsent(t.routerKey, t.path, host.toByteArray(Charsets.UTF_8)) } catch (e: Exception) { false }
        if (!ok) throw AdException(AdErr.BACKUP_FAILED, "could not save the original login page; nothing was changed")
    }

    private suspend fun writeVerified(path: String, newBytes: ByteArray, original: ByteArray) {
        try { gw.write(path, newBytes) }
        catch (e: CancellationException) { rollback(path, original); throw e }
        catch (e: Exception) { throw failAndRollback(path, original, "upload failed: " + e.message, e) }
        val back = try { gw.read(path) }
        catch (e: CancellationException) { rollback(path, original); throw e }
        catch (e: Exception) { throw failAndRollback(path, original, "verification read failed: " + e.message, e) }
        if (!back.contentEquals(newBytes)) throw failAndRollback(path, original, "the router copy differs from what was uploaded", null)
    }

    private suspend fun rollback(path: String, original: ByteArray): Boolean = withContext(NonCancellable) {
        try { gw.write(path, original); gw.read(path).contentEquals(original) } catch (e: Exception) { false }
    }

    private suspend fun failAndRollback(path: String, original: ByteArray, why: String, cause: Throwable?): AdException =
        if (rollback(path, original)) AdException(AdErr.ROLLED_BACK, "$why; the previous page was restored", retryable = true, cause = cause)
        else AdException(AdErr.ROLLBACK_FAILED, "$why; could not restore the previous page, restore it from the MGTik backup", retryable = true, cause = cause)

    private fun map(r: AdBlockCodec.Refusal): String = when (r) {
        AdBlockCodec.Refusal.INVALID_ID, AdBlockCodec.Refusal.INVALID_BODY -> AdErr.INVALID
        AdBlockCodec.Refusal.NO_ANCHOR -> AdErr.NO_ANCHOR
        AdBlockCodec.Refusal.CORRUPT_BLOCK -> AdErr.CORRUPT_BLOCK
    }
}
