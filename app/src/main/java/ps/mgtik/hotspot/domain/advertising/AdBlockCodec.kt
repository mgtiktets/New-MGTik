package ps.mgtik.hotspot.domain.advertising

import java.security.MessageDigest

/**
 * AdBlockCodec - اكتشاف وإدراج واستبدال وحذف Block إعلان MGTik داخل نص صفحة Login، دون أي اتصال بالراوتر.
 * القواعد: لا نمسّ إلا ما بين علامتي MGTIK_ADVERTISEMENT_START/END:ID (وسطر الفاصل المُدرَج معه)؛
 * الإدراج قبل آخر </body> فقط، ولا صفحة جديدة؛ الحذف يعيد الصفحة الأصلية حرفياً.
 */
object AdBlockCodec {
    const val PREFIX = "MGTIK_ADVERTISEMENT"
    const val DISABLED_BODY = "<!-- MGTIK_ADVERTISEMENT_DISABLED -->"
    const val MAX_BODY_CHARS = 80_000

    private val ID_RE = Regex("^[A-Za-z0-9_-]{1,40}$")
    private val ANY_START_RE = Regex("<!-- " + PREFIX + "_START:([A-Za-z0-9_-]+) -->")

    sealed interface Scan {
        object None : Scan
        data class Found(val id: String, val start: Int, val end: Int, val body: String) : Scan
        data class Invalid(val reason: String) : Scan
    }

    enum class Refusal { INVALID_ID, INVALID_BODY, NO_ANCHOR, CORRUPT_BLOCK }

    sealed interface Edit {
        data class Ok(val html: String, val bodyHash: String?) : Edit
        data class Refused(val reason: Refusal, val detail: String) : Edit
    }

    fun isValidId(id: String): Boolean = ID_RE.matches(id)
    fun startMarker(id: String): String = "<!-- " + PREFIX + "_START:" + id + " -->"
    fun endMarker(id: String): String = "<!-- " + PREFIX + "_END:" + id + " -->"

    fun normalize(s: String): String = s.replace("\r\n", "\n")

    fun sha256Hex(s: String): String =
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    /** بصمة محتوى الـ Block (بعد توحيد نهايات الأسطر) فلا يغيّرها اختلاف CRLF/LF في الصفحة. */
    fun bodyHash(body: String): String = sha256Hex(normalize(body).trim('\n'))

    fun listIds(html: String): List<String> = ANY_START_RE.findAll(html).map { it.groupValues[1] }.distinct().toList()

    fun scan(html: String, id: String): Scan {
        if (!isValidId(id)) return Scan.Invalid("invalid id")
        val s = startMarker(id)
        val e = endMarker(id)
        val sCount = count(html, s)
        val eCount = count(html, e)
        if (sCount == 0 && eCount == 0) return Scan.None
        if (sCount != 1 || eCount != 1) return Scan.Invalid("unbalanced markers: start=" + sCount + " end=" + eCount)
        val si = html.indexOf(s)
        val ei = html.indexOf(e)
        if (ei < si) return Scan.Invalid("end marker before start marker")
        val body = html.substring(si + s.length, ei).trim('\r', '\n')
        return Scan.Found(id, si, ei + e.length, body)
    }

    /** يدرج الـ Block إن لم يوجد، أو يستبدله هو فقط إن وجد (لا تكرار مهما أُعيد التنفيذ). */
    fun upsert(html: String, id: String, body: String): Edit {
        if (!isValidId(id)) return Edit.Refused(Refusal.INVALID_ID, id)
        val clean = normalize(body).trim('\n')
        if (clean.isBlank() || clean.length > MAX_BODY_CHARS ||
            clean.contains(PREFIX + "_START") || clean.contains(PREFIX + "_END")
        ) return Edit.Refused(Refusal.INVALID_BODY, "body is empty, too large or contains MGTik markers")
        val eol = if (html.contains("\r\n")) "\r\n" else "\n"
        val block = startMarker(id) + eol + clean.replace("\n", eol) + eol + endMarker(id)
        return when (val sc = scan(html, id)) {
            is Scan.Invalid -> Edit.Refused(Refusal.CORRUPT_BLOCK, sc.reason)
            is Scan.Found -> Edit.Ok(html.substring(0, sc.start) + block + html.substring(sc.end), bodyHash(clean))
            is Scan.None -> {
                val anchor = html.lastIndexOf("</body>", ignoreCase = true)
                if (anchor < 0) Edit.Refused(Refusal.NO_ANCHOR, "page has no </body>")
                else Edit.Ok(html.substring(0, anchor) + block + eol + html.substring(anchor), bodyHash(clean))
            }
        }
    }

    /** يحذف الـ Block مع سطر الفاصل التالي له فقط. غيابه ليس خطأ (يعيد الصفحة كما هي). */
    fun remove(html: String, id: String): Edit =
        when (val sc = scan(html, id)) {
            is Scan.Invalid -> Edit.Refused(Refusal.CORRUPT_BLOCK, sc.reason)
            is Scan.None -> Edit.Ok(html, null)
            is Scan.Found -> {
                var end = sc.end
                if (html.startsWith("\r\n", end)) end += 2 else if (html.startsWith("\n", end)) end += 1
                Edit.Ok(html.substring(0, sc.start) + html.substring(end), null)
            }
        }

    /** الصفحة المضيفة بدون Block (null إن كانت العلامات تالفة). */
    fun hostOf(html: String, id: String): String? = (remove(html, id) as? Edit.Ok)?.html

    fun hostHash(html: String, id: String): String? = hostOf(html, id)?.let { sha256Hex(it) }

    /** فحص السلامة قبل الرفع: الصفحة بعد التعديل مطابقة حرفياً للأصل عند استبعاد Block الإعلان. */
    fun safeEditCheck(before: String, after: String, id: String): Boolean {
        val b = hostOf(before, id) ?: return false
        val a = hostOf(after, id) ?: return false
        return a == b
    }

    private fun count(h: String, n: String): Int {
        var c = 0
        var i = h.indexOf(n)
        while (i >= 0) { c++; i = h.indexOf(n, i + n.length) }
        return c
    }
}

data class AdDetection(
    val status: AdInstallStatus,
    val reason: String? = null,
    /** تغيّرت الصفحة المضيفة خارج MGTik منذ آخر كتابة (معلومة تحذيرية، لا تُفشل الاكتشاف). */
    val hostChanged: Boolean = false,
    val foundBody: String? = null,
    val otherIds: List<String> = emptyList()
)

/** يحدد الحالة الفعلية من نص الصفحة المقروء حديثاً + السجل المحلي. [html] = null يعني تعذّرت القراءة. */
object AdDetector {
    fun detect(html: String?, record: AdRecord?, id: String): AdDetection {
        if (html == null) return AdDetection(status = AdInstallStatus.ERROR, reason = "login page could not be read")
        val others = AdBlockCodec.listIds(html).filter { it != id }
        return when (val sc = AdBlockCodec.scan(html, id)) {
            is AdBlockCodec.Scan.Invalid ->
                AdDetection(status = AdInstallStatus.ERROR, reason = sc.reason, otherIds = others)
            is AdBlockCodec.Scan.None ->
                AdDetection(
                    status = if (record?.installedAt != null) AdInstallStatus.MISSING else AdInstallStatus.NOT_INSTALLED,
                    otherIds = others
                )
            is AdBlockCodec.Scan.Found -> {
                if (record == null) {
                    AdDetection(status = AdInstallStatus.ERROR, reason = "block is not in the local registry", foundBody = sc.body, otherIds = others)
                } else {
                    val hostChanged = record.hostHash != null && record.hostHash != AdBlockCodec.hostHash(html, id)
                    val installed = record.installedHash
                    val status = when {
                        installed == null || AdBlockCodec.bodyHash(sc.body) != installed -> AdInstallStatus.MODIFIED_EXTERNALLY
                        AdBlockCodec.normalize(sc.body) == AdBlockCodec.DISABLED_BODY -> AdInstallStatus.DISABLED
                        record.revision > 1 -> AdInstallStatus.UPDATED
                        else -> AdInstallStatus.INSTALLED
                    }
                    AdDetection(status = status, hostChanged = hostChanged, foundBody = sc.body, otherIds = others)
                }
            }
        }
    }
}
