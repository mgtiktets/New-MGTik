package ps.mgtik.hotspot.dbcenter.portable

import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import ps.mgtik.hotspot.data.dbbackup.ChunkedAead
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** معلومات علنية في رأس الملف (غير مشفّرة لكنها مُصدَّقة): تكفي لعرض «ما هذه النسخة» قبل إدخال كلمة المرور. لا أسماء ولا أسرار. */
@Serializable
data class PortableHeader(
    val format: Int,
    val createdAt: Long,
    val appVersion: String,
    val label: String? = null,
    /** DbId.name → (user_version, identity_hash) للقواعد الداخلة في النسخة. */
    val schemas: Map<String, SchemaStamp> = emptyMap(),
    val groups: List<String> = emptyList(),
    val kdf: String = KDF_NAME,
    val iterations: Int,
    val salt: String,
    /** HMAC من المفتاح المشتق: يفرّق «كلمة مرور خاطئة» عن «ملف تالف». */
    val verifier: String
) {
    companion object { const val KDF_NAME = "PBKDF2WithHmacSHA256" }
}

@Serializable
data class SchemaStamp(val userVersion: Int, val identityHash: String? = null)

class WrongPasswordException : Exception("wrong password (or the header was altered)")
class CorruptArchiveException(msg: String, cause: Throwable? = null) : Exception(msg, cause)

/**
 * حاوية النسخة المحمولة `.mgpb` — مستقلة تماماً عن Android Keystore:
 *
 *   "MGPB" | version:1 | headerLen:4 | headerJson | [ChunkedAead stream: AES-256-GCM مقاطع، IV عشوائي، AAD=(رقم،أخير)]
 *
 *  - المفتاح الرئيسي = PBKDF2-HMAC-SHA256(كلمة المرور، salt عشوائي 16 بايت، [DEFAULT_ITERATIONS] تكرار) ويُخزَّن عدد التكرارات في الرأس.
 *  - مفتاح التشفير = HMAC(master, "mgpb-enc-v1" ‖ SHA-256(headerJson)) ⇒ أي تعديل في الرأس يُفشل فك التشفير (الرأس مُصدَّق ضمنياً).
 *  - verifier = HMAC(master, "mgpb-verify-v1"): تمييز كلمة المرور الخاطئة؛ أما الفشل بعد نجاح verifier فيعني ملفاً تالفاً/معبوثاً.
 *  - لا كلمة مرور ⇒ لا نسخة: لا وضع غير مشفّر ولا تُحفظ كلمة المرور في أي مكان.
 *  تعمل على JVM وAndroid 8+ (PBKDF2WithHmacSHA256 متاحة من API 26).
 */
class PortableCrypto(private val random: SecureRandom = SecureRandom(), private val iterations: Int = DEFAULT_ITERATIONS, allowWeakForTests: Boolean = false) {
    init { require(allowWeakForTests || iterations >= MIN_CREATE_ITERATIONS) { "iterations below the secure minimum" } }

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private fun master(password: CharArray, salt: ByteArray, iter: Int): ByteArray {
        // NFKC: نفس كلمة المرور المكتوبة بلوحة/نظام آخر (صيغ يونيكود مختلفة للحرف نفسه) تُنتج المفتاح نفسه
        val normalized = java.text.Normalizer.normalize(String(password), java.text.Normalizer.Form.NFKC).toCharArray()
        val spec = PBEKeySpec(normalized, salt, iter, 256)
        try { return SecretKeyFactory.getInstance(PortableHeader.KDF_NAME).generateSecret(spec).encoded } finally { spec.clearPassword(); normalized.fill('\u0000') }
    }

    private fun hmac(key: ByteArray, vararg parts: ByteArray): ByteArray {
        val m = Mac.getInstance("HmacSHA256"); m.init(SecretKeySpec(key, "HmacSHA256"))
        parts.forEach { m.update(it) }; return m.doFinal()
    }

    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b)
    private fun b64(b: ByteArray) = Base64.getEncoder().encodeToString(b)

    /** يبني الرأس (مع salt وverifier جديدين) ويشفّر [plain] إلى [out]. يُرجع الرأس النهائي وبصمة المحتوى الأصلي. */
    fun seal(plain: File, template: PortableHeader, password: CharArray, out: File): Pair<PortableHeader, ChunkedAead.Digest> {
        require(password.isNotEmpty()) { "empty password" }
        val salt = ByteArray(16).also { random.nextBytes(it) }
        val master = master(password, salt, iterations)
        val header = template.copy(kdf = PortableHeader.KDF_NAME, iterations = iterations, salt = b64(salt), verifier = b64(hmac(master, "mgpb-verify-v1".toByteArray())))
        val headerBytes = json.encodeToString(header).toByteArray(Charsets.UTF_8)
        val key = SecretKeySpec(hmac(master, "mgpb-enc-v1".toByteArray(), sha(headerBytes)), "AES")
        master.fill(0)
        val part = File(out.path + ".part")
        try {
            val digest = part.outputStream().buffered().use { o ->
                o.write(MAGIC); o.write(VERSION.toInt()); o.write(ByteBuffer.allocate(4).putInt(headerBytes.size).array()); o.write(headerBytes)
                plain.inputStream().buffered().use { ChunkedAead(key, random).encrypt(it, o) }
            }
            if (!part.renameTo(out)) { out.writeBytes(part.readBytes()); part.delete() }
            return header to digest
        } catch (e: Exception) { part.delete(); throw e }
    }

    /** يقرأ الرأس فقط (لا كلمة مرور). يرمي [CorruptArchiveException] لملف ليس نسخة محمولة. */
    fun readHeader(file: File): PortableHeader = file.inputStream().buffered().use { readHeaderAndBytes(it).first }

    private fun readHeaderAndBytes(input: java.io.InputStream): Pair<PortableHeader, ByteArray> {
        val din = DataInputStream(input)
        try {
            val magic = ByteArray(4); din.readFully(magic)
            if (!magic.contentEquals(MAGIC)) throw CorruptArchiveException("not a MGTik portable backup")
            val ver = din.readUnsignedByte()
            if (ver != VERSION.toInt()) throw CorruptArchiveException("unsupported container version $ver")
            val len = din.readInt()
            if (len <= 0 || len > MAX_HEADER) throw CorruptArchiveException("bad header length")
            val bytes = ByteArray(len); din.readFully(bytes)
            val header = try { json.decodeFromString<PortableHeader>(String(bytes, Charsets.UTF_8)) } catch (e: Exception) { throw CorruptArchiveException("unreadable header", e) }
            if (header.kdf != PortableHeader.KDF_NAME || header.iterations !in MIN_READ_ITERATIONS..MAX_READ_ITERATIONS) throw CorruptArchiveException("unsupported key derivation parameters")
            return header to bytes
        } catch (e: EOFException) { throw CorruptArchiveException("file too short", e) }
    }

    /**
     * يفك التشفير إلى [dest] بعد التحقق من كلمة المرور ومن كل مقطع. يرمي [WrongPasswordException] أو [CorruptArchiveException].
     * يعمل بالتدفق: لا يحمّل الملف في الذاكرة.
     */
    fun open(file: File, password: CharArray, dest: File): Pair<PortableHeader, ChunkedAead.Digest> {
        file.inputStream().buffered().use { input ->
            val (header, headerBytes) = readHeaderAndBytes(input)
            val master = master(password, Base64.getDecoder().decode(header.salt), header.iterations)
            try {
                val expected = Base64.getDecoder().decode(header.verifier)
                if (!MessageDigest.isEqual(expected, hmac(master, "mgpb-verify-v1".toByteArray()))) throw WrongPasswordException()
                val key = SecretKeySpec(hmac(master, "mgpb-enc-v1".toByteArray(), sha(headerBytes)), "AES")
                dest.parentFile?.mkdirs()
                try {
                    val d = dest.outputStream().buffered().use { o -> ChunkedAead(key, random).decrypt(input, o) }
                    return header to d
                } catch (e: ChunkedAead.TamperedException) { dest.delete(); throw CorruptArchiveException(e.message ?: "archive corrupted", e) }
            } finally { master.fill(0) }
        }
    }

    /** تحقق كامل بلا كتابة قرص (يفك ويرمي الناتج). */
    fun verify(file: File, password: CharArray): Pair<PortableHeader, ChunkedAead.Digest> {
        val sink = object : OutputStream() { override fun write(b: Int) {}; override fun write(b: ByteArray, off: Int, len: Int) {} }
        file.inputStream().buffered().use { input ->
            val (header, headerBytes) = readHeaderAndBytes(input)
            val master = master(password, Base64.getDecoder().decode(header.salt), header.iterations)
            try {
                if (!MessageDigest.isEqual(Base64.getDecoder().decode(header.verifier), hmac(master, "mgpb-verify-v1".toByteArray()))) throw WrongPasswordException()
                val key = SecretKeySpec(hmac(master, "mgpb-enc-v1".toByteArray(), sha(headerBytes)), "AES")
                try { return header to ChunkedAead(key, random).decrypt(input, sink) }
                catch (e: ChunkedAead.TamperedException) { throw CorruptArchiveException(e.message ?: "archive corrupted", e) }
            } finally { master.fill(0) }
        }
    }

    companion object {
        private val MAGIC = byteArrayOf('M'.code.toByte(), 'G'.code.toByte(), 'P'.code.toByte(), 'B'.code.toByte())
        private const val VERSION: Byte = 1
        const val DEFAULT_ITERATIONS = 600_000
        const val MIN_CREATE_ITERATIONS = 200_000
        private const val MIN_READ_ITERATIONS = 1_000
        private const val MAX_READ_ITERATIONS = 10_000_000
        private const val MAX_HEADER = 64 * 1024
        const val EXTENSION = "mgpb"
        const val MIN_PASSWORD_LENGTH = 8

        /** تقييم بسيط لقوة كلمة المرور للواجهة (0..4): الطول والتنوع؛ ليس بديلاً عن الاشتقاق البطيء. */
        fun passwordStrength(p: CharArray): Int {
            if (p.size < MIN_PASSWORD_LENGTH) return 0
            var score = 1
            if (p.size >= 12) score++
            val classes = listOf(p.any { it.isLowerCase() }, p.any { it.isUpperCase() }, p.any { it.isDigit() }, p.any { !it.isLetterOrDigit() }).count { it }
            if (classes >= 3) score++
            if (p.size >= 16 && classes >= 2) score++
            return score.coerceAtMost(4)
        }
    }
}
