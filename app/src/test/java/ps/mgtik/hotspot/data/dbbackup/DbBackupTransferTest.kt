package ps.mgtik.hotspot.data.dbbackup

import org.junit.Test
import ps.mgtik.hotspot.domain.dbbackup.*
import java.io.*
import java.net.ServerSocket
import java.security.MessageDigest
import javax.crypto.KeyGenerator
import kotlin.concurrent.thread


fun sha(b: ByteArray) = ChunkedAead.hex(MessageDigest.getInstance("SHA-256").digest(b))
fun key() = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

/** خادم FTP وهمي: ملفات في الذاكرة، PASV، REST، SIZE، STOR، DELE. */
class FakeFtp(val files: MutableMap<String, ByteArray>, val pass: String = "pw", val cutAfter: Int = -1) : Closeable {
    val ss = ServerSocket(0); val port get() = ss.localPort
    init { thread(isDaemon = true) { while (!ss.isClosed) { val c = try { ss.accept() } catch (e: Exception) { break }; thread(isDaemon = true) { serve(c) } } } }
    fun serve(c: java.net.Socket) {
        val r = c.getInputStream().bufferedReader(); val w = c.getOutputStream()
        fun say(s: String) { w.write((s + "\r\n").toByteArray()); w.flush() }
        say("220 fake")
        var rest = 0L; var pasv: ServerSocket? = null; var authed = false; var user = ""
        while (true) {
            val line = r.readLine() ?: break; val cmd = line.substringBefore(' ').uppercase(); val arg = line.substringAfter(' ', "")
            when (cmd) {
                "USER" -> { user = arg; say("331 pw") }
                "PASS" -> if (user == "admin" && arg == pass) { authed = true; say("230 ok") } else say("530 bad")
                "TYPE" -> say("200 ok")
                "SIZE" -> say(files[arg]?.let { "213 ${it.size}" } ?: "550 none")
                "DELE" -> say(if (files.remove(arg) != null) "250 ok" else "550 none")
                "REST" -> { rest = arg.toLong(); say("350 ok") }
                "PASV" -> { pasv = ServerSocket(0); val p = pasv!!.localPort; say("227 Entering Passive Mode (127,0,0,1,${p / 256},${p % 256})") }
                "RETR" -> { val d = files[arg]; if (d == null) say("550 none") else { say("150 go"); val s = pasv!!.accept()
                    val out = s.getOutputStream(); val slice = d.copyOfRange(rest.toInt(), d.size)
                    if (cutAfter >= 0 && rest == 0L) { out.write(slice, 0, cutAfter); out.flush(); s.close(); c.close(); return }
                    out.write(slice); out.flush(); s.close(); say("226 done"); rest = 0 } }
                "STOR" -> { say("150 go"); val s = pasv!!.accept(); val b = s.getInputStream().readBytes(); files[arg] = b; s.close(); say("226 done") }
                "QUIT" -> { say("221 bye"); break }
                else -> say("502 no")
            }
        }
        c.close()
    }
    override fun close() { ss.close() }
}

class DbBackupTransferTest {
    @Test fun aead_roundtrip_and_tamper_detection() {

    val k = key(); val aead = ChunkedAead(k)
    val rnd = java.util.Random(1)
    for (size in listOf(0, 1, 65535, 65536, 65537, 300_000)) {
        val data = ByteArray(size).also { rnd.nextBytes(it) }
        val enc = ByteArrayOutputStream(); val d1 = aead.encrypt(ByteArrayInputStream(data), enc)
        check(d1.size == size.toLong() && d1.sha256 == sha(data)) { "digest $size" }
        val dec = ByteArrayOutputStream(); val d2 = aead.decrypt(ByteArrayInputStream(enc.toByteArray()), dec)
        check(dec.toByteArray().contentEquals(data) && d2.sha256 == d1.sha256) { "roundtrip $size" }
        if (size >= 32) check(String(enc.toByteArray(), Charsets.ISO_8859_1).indexOf(String(data.copyOf(16), Charsets.ISO_8859_1)) < 0) { "plaintext leaked" }
    }
    val data = ByteArray(200_000).also { rnd.nextBytes(it) }
    val enc = ByteArrayOutputStream().also { aead.encrypt(ByteArrayInputStream(data), it) }.toByteArray()
    fun expectTamper(label: String, b: ByteArray, a: ChunkedAead = aead) {
        try { a.decrypt(ByteArrayInputStream(b), ByteArrayOutputStream()); error("$label not detected") } catch (e: ChunkedAead.TamperedException) {}
    }
    expectTamper("bitflip", enc.copyOf().also { it[1000] = (it[1000].toInt() xor 1).toByte() })
    expectTamper("truncate-mid", enc.copyOf(enc.size - 10))
    // بتر عند حد مقطع (حذف المقطع الأخير كاملاً): يجب كشفه لأن المقطع الأخير الموسوم غائب
    val firstChunkLen = 5 + (5 + 12 + ChunkedAead.CHUNK + 16)
    expectTamper("drop-last-chunk", enc.copyOf(firstChunkLen + (5 + 12 + ChunkedAead.CHUNK + 16)))
    expectTamper("wrong-key", enc, ChunkedAead(key()))
    expectTamper("trailing", enc + byteArrayOf(0))
    expectTamper("empty", ByteArray(0))
    // reorder chunks
    val c = 5 + 12 + ChunkedAead.CHUNK + 16
    val swapped = enc.copyOfRange(0, 5) + enc.copyOfRange(5 + c, 5 + 2 * c) + enc.copyOfRange(5, 5 + c) + enc.copyOfRange(5 + 2 * c, enc.size)
    expectTamper("reorder", swapped)
    

    }

    @Test fun ftp_client_against_fake_server() {
        val rnd = java.util.Random(2)

    val file = ByteArray(150_000).also { rnd.nextBytes(it) }
    val files = mutableMapOf("b1.umb" to file)
    FakeFtp(files).use { srv ->
        FtpClient("127.0.0.1", srv.port, "admin", "pw").use { f ->
            f.connect()
            check(f.size("b1.umb") == 150_000L && f.size("nope.umb") == null)
            val out = ByteArrayOutputStream(); f.retrieve("b1.umb", out); check(out.toByteArray().contentEquals(file))
            val part = ByteArrayOutputStream(); var last = 0L; f.retrieve("b1.umb", part, offset = 100_000) { last = it }
            check(part.size() == 50_000 && last == 150_000L && part.toByteArray().contentEquals(file.copyOfRange(100_000, 150_000))) { "resume" }
            val up = ByteArray(80_000).also { rnd.nextBytes(it) }
            f.store("up.umb", ByteArrayInputStream(up)); check(files["up.umb"]!!.contentEquals(up) && f.size("up.umb") == 80_000L)
            check(f.delete("up.umb") && f.size("up.umb") == null && !f.delete("up.umb"))
            try { f.retrieve("nope.umb", ByteArrayOutputStream()); error("should fail") } catch (e: DbBackupException) { check(e.code == DbErr.TRANSFER) }
        }
    }
    // bad password
    FakeFtp(mutableMapOf(), pass = "other").use { srv ->
        try { FtpClient("127.0.0.1", srv.port, "admin", "pw").use { it.connect() }; error("auth") } catch (e: DbBackupException) { check(e.code == DbErr.ROUTER) { e.code } }
    }
    // unreachable -> retryable FTP_UNREACHABLE
    val dead = ServerSocket(0).let { val p = it.localPort; it.close(); p }
    try { FtpClient("127.0.0.1", dead, "a", "b", connectTimeoutMs = 500).use { it.connect() }; error("unreach") } catch (e: DbBackupException) { check(e.code == DbErr.FTP_UNREACHABLE && e.retryable) }
    // interrupted download -> retryable, partial bytes observed; resume completes
    FakeFtp(mutableMapOf("b1.umb" to file), cutAfter = 60_000).use { srv ->
        val partial = ByteArrayOutputStream()
        try { FtpClient("127.0.0.1", srv.port, "admin", "pw").use { it.connect(); it.retrieve("b1.umb", partial) }; error("cut") }
        catch (e: DbBackupException) { check(e.retryable) { "retryable" } }
        check(partial.size() in 1..60_000) { "partial=${partial.size()}" }
        FtpClient("127.0.0.1", srv.port, "admin", "pw").use { it.connect(); it.retrieve("b1.umb", partial, offset = partial.size().toLong()) }
        check(partial.toByteArray().contentEquals(file)) { "resumed content" }
    }
    }
}
