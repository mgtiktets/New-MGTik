package ps.mgtik.hotspot.domain.export

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream

class VerifiedTextWriterTest {
    @Test fun writes_utf8_arabic_and_verifies_by_read_back() {
        val sink = ByteArrayOutputStream()
        val text = "username\tpassword\nمستخدم1\tكلمة\n"
        val r = VerifiedTextWriter.write(text, { sink }, { ByteArrayInputStream(sink.toByteArray()) })
        assertEquals(TextWriteResult.Ok(text.toByteArray(Charsets.UTF_8).size), r)
        assertArrayEquals(text.toByteArray(Charsets.UTF_8), sink.toByteArray())
    }

    @Test fun empty_content_is_never_reported_as_success() {
        assertEquals(TextWriteResult.EmptyContent, VerifiedTextWriter.write("", { ByteArrayOutputStream() }))
    }

    @Test fun empty_file_after_write_is_detected_as_mismatch() {
        // سلوك مزوّد يتجاهل الكتابة: الملف يبقى فارغاً → يجب ألا يُعلن النجاح
        val r = VerifiedTextWriter.write("abc", { ByteArrayOutputStream() }, { ByteArrayInputStream(ByteArray(0)) })
        assertEquals(TextWriteResult.Mismatch(3, 0), r)
    }

    @Test fun null_stream_is_cannot_open() {
        assertEquals(TextWriteResult.CannotOpen, VerifiedTextWriter.write("abc", { null }))
    }

    @Test fun io_error_is_surfaced_with_cause() {
        val bad = object : OutputStream() { override fun write(b: Int) = throw IOException("disk full") }
        val r = VerifiedTextWriter.write("abc", { bad })
        assertTrue(r is TextWriteResult.Failed && (r as TextWriteResult.Failed).error.message == "disk full")
    }

    @Test fun without_read_back_success_means_written_and_flushed() {
        assertEquals(TextWriteResult.Ok(3), VerifiedTextWriter.write("abc", { ByteArrayOutputStream() }, null))
    }
}
