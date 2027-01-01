package ps.mgtik.hotspot.data.dbbackup

import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.io.PushbackInputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * تشفير مُصدَّق (AES-256-GCM) على مقاطع: كل مقطع بـ IV عشوائي وAAD = (رقم المقطع، علم الأخير). التعديل أو إعادة الترتيب أو
 * البتر يُكشف (الأخير يُكتب دائماً). صيغة الملف: "MGBK"+1 ثم مقاطع [flag:1][len:4][iv:12][cipher+tag].
 * يعيد SHA-256 للمحتوى الأصلي وحجمه ليُخزَّنا كبصمة سلامة مستقلة عن التشفير.
 */
class ChunkedAead(private val key: SecretKey, private val random: SecureRandom = SecureRandom()) {

    class TamperedException(msg: String, cause: Throwable? = null) : Exception(msg, cause)
    data class Digest(val sha256: String, val size: Long)

    private fun aad(index: Long, last: Boolean): ByteArray = ByteBuffer.allocate(9).putLong(index).put(if (last) 1 else 0).array()

    fun encrypt(input: InputStream, output: OutputStream): Digest {
        val sha = MessageDigest.getInstance("SHA-256")
        val src = PushbackInputStream(input, 1)
        output.write(MAGIC); output.write(VERSION.toInt())
        val buf = ByteArray(CHUNK)
        var index = 0L
        var total = 0L
        while (true) {
            val n = fill(src, buf)
            val probe = src.read()
            val last = probe < 0
            if (!last) src.unread(probe)
            sha.update(buf, 0, n); total += n
            val iv = ByteArray(IV_LEN).also { random.nextBytes(it) }
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
            c.updateAAD(aad(index, last))
            val ct = c.doFinal(buf, 0, n)
            output.write(if (last) 1 else 0)
            output.write(ByteBuffer.allocate(4).putInt(ct.size).array())
            output.write(iv); output.write(ct)
            index++
            if (last) break
        }
        output.flush()
        return Digest(hex(sha.digest()), total)
    }

    /** يفك التشفير إلى [output] ويتحقق من كل مقطع؛ يرمي [TamperedException] عند أي عبث/بتر/مفتاح خاطئ. */
    fun decrypt(input: InputStream, output: OutputStream): Digest {
        val head = ByteArray(5)
        try { readFully(input, head) } catch (e: EOFException) { throw TamperedException("header missing", e) }
        if (!head.copyOfRange(0, 4).contentEquals(MAGIC) || head[4] != VERSION) throw TamperedException("bad header")
        val sha = MessageDigest.getInstance("SHA-256")
        var index = 0L
        var total = 0L
        while (true) {
            val meta = ByteArray(5)
            try { readFully(input, meta) } catch (e: EOFException) { throw TamperedException("truncated (no final chunk)", e) }
            val last = meta[0].toInt() == 1
            val len = ByteBuffer.wrap(meta, 1, 4).int
            if (len < TAG_BITS / 8 || len > CHUNK + TAG_BITS / 8) throw TamperedException("bad chunk length")
            val iv = ByteArray(IV_LEN); val ct = ByteArray(len)
            try { readFully(input, iv); readFully(input, ct) } catch (e: EOFException) { throw TamperedException("truncated chunk", e) }
            val plain = try {
                val c = Cipher.getInstance("AES/GCM/NoPadding")
                c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
                c.updateAAD(aad(index, last))
                c.doFinal(ct)
            } catch (e: java.security.GeneralSecurityException) { throw TamperedException("authentication failed at chunk $index", e) }
            output.write(plain); sha.update(plain); total += plain.size
            index++
            if (last) break
        }
        if (input.read() >= 0) throw TamperedException("trailing data after final chunk")
        output.flush()
        return Digest(hex(sha.digest()), total)
    }

    private fun fill(src: InputStream, buf: ByteArray): Int {
        var off = 0
        while (off < buf.size) { val r = src.read(buf, off, buf.size - off); if (r < 0) break; off += r }
        return off
    }

    private fun readFully(src: InputStream, buf: ByteArray) {
        var off = 0
        while (off < buf.size) { val r = src.read(buf, off, buf.size - off); if (r < 0) throw EOFException(); off += r }
    }

    companion object {
        private val MAGIC = byteArrayOf('M'.code.toByte(), 'G'.code.toByte(), 'B'.code.toByte(), 'K'.code.toByte())
        private const val VERSION: Byte = 1
        const val CHUNK = 64 * 1024
        private const val IV_LEN = 12
        private const val TAG_BITS = 128
        fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    }
}
