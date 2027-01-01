package ps.mgtik.hotspot.data.dbbackup

import ps.mgtik.hotspot.domain.dbbackup.DbBackupException
import ps.mgtik.hotspot.domain.dbbackup.DbErr
import java.io.BufferedReader
import java.io.Closeable
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket

/**
 * عميل FTP أدنى لنقل ملفات .umb من/إلى الراوتر (واجهة API الخاصة بـ RouterOS لا تنقل ملفات). سلبي (PASV) ثنائي (TYPE I)، يدعم
 * SIZE وREST (استئناف التنزيل) وSTOR وDELE. حظر: لا يُرسل بيانات الدخول إلا لعنوان الراوتر المُعدّ. FTP غير مشفّر: يُستعمل على الشبكة
 * المحلية فقط، وكل ملف يُحمى بصمةً (SHA-256) وتشفيراً محلياً بعد وصوله.
 * كل الدوال حاجبة: تُستدعى من Dispatchers.IO.
 */
class FtpClient(
    private val host: String,
    private val port: Int,
    private val user: String,
    private val password: String,
    private val connectTimeoutMs: Int = 8_000,
    private val readTimeoutMs: Int = 20_000
) : Closeable {

    private var control: Socket? = null
    private var reader: BufferedReader? = null
    private var writer: OutputStream? = null

    class Reply(val code: Int, val text: String)

    fun connect() {
        try {
            val s = openSocket(port)
            control = s
            reader = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.UTF_8))
            writer = s.getOutputStream()
        } catch (e: java.io.IOException) {
            throw DbBackupException(DbErr.FTP_UNREACHABLE, "FTP connect failed to $host:$port: ${e.message}. Enable /ip service ftp on the router.", retryable = true, cause = e)
        }
        expect(read(), 220)
        val u = cmd("USER $user")
        if (u.code == 331) expect(cmd("PASS $password"), 230) else expect(u, 230)
        expect(cmd("TYPE I"), 200)
    }

    fun size(path: String): Long? {
        val r = cmd("SIZE $path")
        return if (r.code == 213) r.text.trim().toLongOrNull() else null
    }

    fun delete(path: String): Boolean = cmd("DELE $path").code == 250

    /** RNFR/RNTO (إعادة تسمية أو نقل). دعم RouterOS له غير مثبت على جهاز: المستدعي يتحقق بقراءة القائمة. */
    fun rename(from: String, to: String) {
        val a = cmd("RNFR $from")
        if (a.code != 350) throw DbBackupException(DbErr.TRANSFER, "RNFR rejected: ${a.code} ${a.text}")
        val b = cmd("RNTO $to")
        if (b.code != 250) throw DbBackupException(DbErr.TRANSFER, "RNTO rejected: ${b.code} ${b.text}")
    }

    /** MKD؛ true إن أُنشئ، false إن رفضه الراوتر (غالباً لأنه موجود). لا يرمي: STOR اللاحق هو الحكم. */
    fun mkdir(path: String): Boolean = cmd("MKD $path").code == 257

    /** ينزّل [path] إلى [sink] ابتداءً من [offset] (استئناف). يعيد عدد ما نُقل في هذه الجلسة. */
    fun retrieve(path: String, sink: OutputStream, offset: Long = 0, onProgress: (Long) -> Unit = {}): Long {
        val data = openPassive()
        try {
            if (offset > 0) expect(cmd("REST $offset"), 350)
            val r = cmd("RETR $path")
            if (r.code != 150 && r.code != 125) throw DbBackupException(DbErr.TRANSFER, "RETR $path rejected: ${r.code} ${r.text}")
            val n = pump(data.getInputStream(), sink) { onProgress(offset + it) }
            data.close()
            val done = read()
            if (done.code != 226 && done.code != 250) throw DbBackupException(DbErr.TRANSFER, "RETR incomplete: ${done.code} ${done.text}", retryable = true)
            return n
        } catch (e: java.io.IOException) {
            throw DbBackupException(DbErr.TRANSFER, "download interrupted: ${e.message}", retryable = true, cause = e)
        } finally { runCatching { data.close() } }
    }

    /** STOR، أو APPE عند [append] (دعم RouterOS لـ APPE غير مثبت: المستدعي يتحقق من الناتج). */
    fun store(path: String, source: InputStream, onProgress: (Long) -> Unit = {}, append: Boolean = false): Long {
        val verb = if (append) "APPE" else "STOR"
        val data = openPassive()
        try {
            val r = cmd("$verb $path")
            if (r.code != 150 && r.code != 125) throw DbBackupException(DbErr.TRANSFER, "$verb $path rejected: ${r.code} ${r.text}")
            val n = pump(source, data.getOutputStream(), onProgress)
            data.getOutputStream().flush(); data.close()
            val done = read()
            if (done.code != 226 && done.code != 250) throw DbBackupException(DbErr.TRANSFER, "STOR incomplete: ${done.code} ${done.text}", retryable = true)
            return n
        } catch (e: java.io.IOException) {
            throw DbBackupException(DbErr.TRANSFER, "upload interrupted: ${e.message}", retryable = true, cause = e)
        } finally { runCatching { data.close() } }
    }

    override fun close() {
        runCatching { if (control?.isClosed == false) { writeLine("QUIT") } }
        runCatching { control?.close() }
    }

    // ---- داخلي ----
    private fun pump(src: InputStream, dst: OutputStream, onProgress: (Long) -> Unit): Long {
        val buf = ByteArray(32 * 1024); var total = 0L
        while (true) { val r = src.read(buf); if (r < 0) break; dst.write(buf, 0, r); total += r; onProgress(total) }
        return total
    }

    private fun openPassive(): Socket {
        val r = cmd("PASV")
        if (r.code != 227) throw DbBackupException(DbErr.TRANSFER, "PASV failed: ${r.code} ${r.text}")
        val m = Regex("(\\d+),(\\d+),(\\d+),(\\d+),(\\d+),(\\d+)").find(r.text)
            ?: throw DbBackupException(DbErr.TRANSFER, "bad PASV reply: ${r.text}")
        val p = m.groupValues.drop(1).map { it.toInt() }
        val dataPort = p[4] * 256 + p[5]
        // نتصل بعنوان التحكم نفسه لا بعنوان PASV (تجاوز NAT/عنوان داخلي مختلف)
        return try {
            openSocket(dataPort)
        } catch (e: java.io.IOException) {
            throw DbBackupException(DbErr.FTP_UNREACHABLE, "FTP data connection failed: ${e.message}", retryable = true, cause = e)
        }
    }

    // لا نستعمل apply على Socket: داخله يحجب `port` خاصيةُ Socket.port (=0) فيُتصل بالمنفذ 0
    private fun openSocket(targetPort: Int): Socket {
        val s = Socket()
        try {
            s.soTimeout = readTimeoutMs
            s.connect(InetSocketAddress(host, targetPort), connectTimeoutMs)
        } catch (e: java.io.IOException) { runCatching { s.close() }; throw e }
        return s
    }

    private fun writeLine(s: String) { // سطر جديد داخل مسار = أمر FTP ثانٍ (حقن أوامر): يُرفض كل محرف تحكم قبل الإرسال. الترميز UTF-8 كي لا تتحول العربية إلى «?»
        if (s.any { it.isISOControl() }) throw DbBackupException(DbErr.TRANSFER, "control character in FTP command")
        writer!!.write((s + "\r\n").toByteArray(Charsets.UTF_8)); writer!!.flush() }

    private fun cmd(s: String): Reply {
        try { writeLine(s); return read() } catch (e: java.io.IOException) {
            throw DbBackupException(DbErr.FTP_UNREACHABLE, "FTP control connection lost: ${e.message}", retryable = true, cause = e)
        }
    }

    private fun read(): Reply {
        val r = reader ?: throw DbBackupException(DbErr.FTP_UNREACHABLE, "FTP not connected", retryable = true)
        try {
            val first = r.readLine() ?: throw DbBackupException(DbErr.FTP_UNREACHABLE, "FTP closed", retryable = true)
            if (first.length < 3) throw DbBackupException(DbErr.TRANSFER, "bad FTP reply: $first")
            val code = first.substring(0, 3).toIntOrNull() ?: throw DbBackupException(DbErr.TRANSFER, "bad FTP reply: $first")
            if (first.length > 3 && first[3] == '-') {           // رد متعدد الأسطر ينتهي بـ "code "
                val sb = StringBuilder(first.drop(4))
                while (true) {
                    val l = r.readLine() ?: break
                    if (l.startsWith("$code ")) { sb.append(' ').append(l.drop(4)); break }
                    sb.append(' ').append(l)
                }
                return Reply(code, sb.toString())
            }
            return Reply(code, first.drop(4))
        } catch (e: java.net.SocketTimeoutException) {
            throw DbBackupException(DbErr.FTP_UNREACHABLE, "FTP timeout", retryable = true, cause = e)
        }
    }

    private fun expect(r: Reply, vararg codes: Int) {
        if (r.code !in codes) {
            val auth = r.code == 530
            throw DbBackupException(if (auth) DbErr.ROUTER else DbErr.TRANSFER,
                if (auth) "FTP login rejected (user needs ftp+read+write policy)" else "unexpected FTP reply ${r.code} ${r.text}")
        }
    }
}
