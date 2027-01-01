package ps.mgtik.hotspot.domain.export

import java.io.InputStream
import java.io.OutputStream

/** نتيجة كتابة ملف نصي بعد التحقق منه فعلاً (لا يكفي نجاح إنشاء الملف). */
sealed interface TextWriteResult {
    data class Ok(val bytes: Int) : TextWriteResult
    /** المحتوى المطلوب كتابته فارغ أصلاً: لا يُنشأ ملف فارغ ويُعلن نجاحاً. */
    object EmptyContent : TextWriteResult
    /** تعذّر فتح مجرى الكتابة (المزوّد رفض أو أُلغي الملف). */
    object CannotOpen : TextWriteResult
    /** المكتوب لا يطابق المطلوب (مثلاً ملف فارغ بعد الكتابة). */
    data class Mismatch(val expected: Int, val actual: Int) : TextWriteResult
    data class Failed(val error: Throwable) : TextWriteResult
}

/**
 * يكتب [text] بترميز UTF-8 عبر [openOut] ثم يقرأ الملف من جديد عبر [openIn] ويقارن البايتات بالمكتوبة.
 * نقي (بلا Android) كي يُختبر على JVM. إن لم تتوفر قراءة راجعة ([openIn] = null أو أعاد null) يُكتفى بنجاح الكتابة والتفريغ.
 */
object VerifiedTextWriter {
    fun write(text: String, openOut: () -> OutputStream?, openIn: (() -> InputStream?)? = null): TextWriteResult {
        if (text.isEmpty()) return TextWriteResult.EmptyContent
        val bytes = text.toByteArray(Charsets.UTF_8)
        return try {
            val out = openOut() ?: return TextWriteResult.CannotOpen
            out.use { it.write(bytes); it.flush() }
            val input = openIn?.invoke()
            if (input == null) TextWriteResult.Ok(bytes.size)
            else {
                val actual = input.use { s -> s.readBytes() }
                if (actual.contentEquals(bytes)) TextWriteResult.Ok(bytes.size) else TextWriteResult.Mismatch(bytes.size, actual.size)
            }
        } catch (t: Throwable) {
            TextWriteResult.Failed(t)
        }
    }
}
