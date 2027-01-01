package ps.mgtik.hotspot.dbcenter

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import ps.mgtik.hotspot.dbcenter.portable.*
import java.io.File
import java.security.SecureRandom

/** حاوية .mgpb خالصة JVM (javax.crypto فقط): لا Keystore ولا Android ⇒ برهان أن النسخة تُفك على أي جهاز بكلمة المرور وحدها. */
class PortableCryptoTest {
    @get:Rule val tmp = TemporaryFolder()
    private val pw = "correct horse battery staple".toCharArray()
    private fun crypto() = PortableCrypto(SecureRandom(), iterations = 1_000, allowWeakForTests = true)
    private fun template() = PortableHeader(1, 1_700_000_000_000, "1.2.3", "label", mapOf("CORE" to SchemaStamp(2, "hash")), listOf("CORE_ARCHIVE"), iterations = 0, salt = "", verifier = "")
    private fun payload(n: Int = 300_000) = tmp.newFile().also { f -> f.writeBytes(ByteArray(n) { (it * 31).toByte() }) }

    private fun sealed(plain: File = payload()): Pair<File, File> { val out = File(tmp.root, "b-${System.nanoTime()}.mgpb"); crypto().seal(plain, template(), pw, out); return plain to out }

    @Test fun roundTripOnADifferentInstanceWithOnlyThePassword() {
        val (plain, out) = sealed()
        val dest = File(tmp.root, "out.bin")
        val (h, d) = PortableCrypto(SecureRandom(), iterations = 1_000, allowWeakForTests = true).open(out, pw, dest)   // «جهاز آخر»: كائن جديد، لا حالة مشتركة
        assertArrayEquals(plain.readBytes(), dest.readBytes())
        assertEquals("label", h.label); assertEquals(plain.length(), d.size)
    }

    @Test fun headerReadableWithoutPasswordAndHasNoSecrets() {
        val (_, out) = sealed()
        val h = crypto().readHeader(out)
        assertEquals("1.2.3", h.appVersion); assertEquals(2, h.schemas.getValue("CORE").userVersion)
        assertFalse(String(out.readBytes().copyOf(4096), Charsets.ISO_8859_1).contains(String(pw)))
    }

    @Test fun wrongPasswordIsDistinguishedFromCorruption() {
        val (_, out) = sealed()
        try { crypto().open(out, "wrong password!".toCharArray(), File(tmp.root, "x")); fail() } catch (e: WrongPasswordException) {}
        try { crypto().verify(out, "wrong password!".toCharArray()); fail() } catch (e: WrongPasswordException) {}
    }

    @Test fun flippedPayloadByteIsDetected() {
        val (_, out) = sealed()
        val b = out.readBytes(); b[b.size - 40] = (b[b.size - 40].toInt() xor 1).toByte(); out.writeBytes(b)
        try { crypto().open(out, pw, File(tmp.root, "x")); fail() } catch (e: CorruptArchiveException) {}
        assertFalse("no partial plaintext left behind", File(tmp.root, "x").exists())
    }

    @Test fun truncationAndTrailingGarbageAreDetected() {
        val (_, out) = sealed()
        val b = out.readBytes()
        val cut = File(tmp.root, "cut.mgpb"); cut.writeBytes(b.copyOf(b.size - 100))
        try { crypto().verify(cut, pw); fail() } catch (e: CorruptArchiveException) {}
        val extra = File(tmp.root, "extra.mgpb"); extra.writeBytes(b + byteArrayOf(1, 2, 3))
        try { crypto().verify(extra, pw); fail() } catch (e: CorruptArchiveException) {}
    }

    @Test fun headerTamperingFailsEvenWithTheRightPassword() {
        val (_, out) = sealed()
        val b = out.readBytes(); val i = String(b, Charsets.ISO_8859_1).indexOf("1.2.3")
        b[i] = '9'.code.toByte(); out.writeBytes(b)                    // يغيّر appVersion في الرأس المقروء
        try { crypto().verify(out, pw); fail("header is authenticated through the key derivation") } catch (e: CorruptArchiveException) {}
    }

    @Test fun notAnArchiveIsRejected() {
        val junk = tmp.newFile(); junk.writeBytes("hello world, definitely not a backup".toByteArray())
        try { crypto().readHeader(junk); fail() } catch (e: CorruptArchiveException) {}
        val empty = tmp.newFile(); try { crypto().readHeader(empty); fail() } catch (e: CorruptArchiveException) {}
    }

    @Test fun eachSealUsesFreshSaltAndNonce() {
        val plain = payload(1000)
        val a = File(tmp.root, "a.mgpb"); val b = File(tmp.root, "b.mgpb")
        crypto().seal(plain, template(), pw, a); crypto().seal(plain, template(), pw, b)
        assertNotEquals(crypto().readHeader(a).salt, crypto().readHeader(b).salt)
        assertFalse(a.readBytes().contentEquals(b.readBytes()))
    }

    @Test fun emptyPasswordAndWeakIterationsAreRefusedForRealUse() {
        try { crypto().seal(payload(10), template(), CharArray(0), File(tmp.root, "z")); fail() } catch (e: IllegalArgumentException) {}
        try { PortableCrypto(iterations = 1_000); fail("production constructor must enforce the minimum") } catch (e: IllegalArgumentException) {}
        assertTrue(PortableCrypto.DEFAULT_ITERATIONS >= 600_000)
    }

    @Test fun largePayloadSpansManyChunks() {
        val (plain, out) = sealed(payload(700_000))
        val dest = File(tmp.root, "big"); crypto().open(out, pw, dest)
        assertArrayEquals(plain.readBytes(), dest.readBytes())
    }

    @Test fun passwordStrengthScale() {
        assertEquals(0, PortableCrypto.passwordStrength("short".toCharArray()))
        assertTrue(PortableCrypto.passwordStrength("abcdefgh".toCharArray()) in 1..1)
        assertEquals(4, PortableCrypto.passwordStrength("Tr0ub4dor&3-horse-staple".toCharArray()))
    }

    @Test fun sameUnicodePasswordInDifferentFormsOpensTheArchive() {
        val composed = "caf\u00e9-password".toCharArray(); val decomposed = "cafe\u0301-password".toCharArray()
        val plain = payload(1000); val out = File(tmp.root, "u.mgpb")
        crypto().seal(plain, template(), composed, out)
        crypto().open(out, decomposed, File(tmp.root, "u.bin"))   // لوحة مفاتيح/نظام آخر يكتب الحرف نفسه بصيغة مختلفة
        assertArrayEquals(plain.readBytes(), File(tmp.root, "u.bin").readBytes())
    }
}
