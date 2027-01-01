package ps.mgtik.hotspot.data.servicespackages

import java.io.BufferedReader
import java.io.File
import java.io.IOException
import java.io.InputStreamReader
import java.net.InetSocketAddress
import java.net.Socket

/**
 * عميل FTP صغير (وضع passive) لرفع ملف إلى الراوتر: واجهتا API وREST لا ترفعان ملفات ثنائية.
 * FTP غير مشفّر. اتصال البيانات يُفتح إلى مضيف التحكم نفسه لا إلى العنوان الوارد في رد PASV.
 */
class FtpClient(private val host: String, private val port: Int, private val timeoutMs: Int = 15_000) : AutoCloseable {
    private var socket: Socket? = null
    private lateinit var reader: BufferedReader

    fun login(user: String, password: String) {
        require(listOf(user, password).none { '\r' in it || '\n' in it })
        val s = connect(port)
        socket = s
        reader = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.UTF_8))
        expect(reply(), 220)
        val code = command("USER $user")
        if (code.first != 230) {
            expect(code, 331)
            expect(command("PASS $password"), 230)
        }
        expect(command("TYPE I"), 200)
    }

    fun upload(file: File, remoteName: String, progress: (Long) -> Unit = {}) {
        require(remoteName.matches(Regex("[A-Za-z0-9._-]+")))
        val pasv = command("PASV")
        expect(pasv, 227)
        val numbers = Regex("""(\d+),(\d+),(\d+),(\d+),(\d+),(\d+)""").find(pasv.second)?.groupValues
            ?: throw IOException("Bad PASV reply")
        connect(numbers[5].toInt() * 256 + numbers[6].toInt()).use { data ->
            val start = command("STOR $remoteName")
            if (start.first != 150 && start.first != 125) throw IOException("FTP ${start.first} ${start.second}")
            file.inputStream().use { input ->
                val out = data.getOutputStream()
                val buffer = ByteArray(16 * 1024)
                var sent = 0L
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    sent += n
                    progress(sent)
                }
                out.flush()
            }
        }
        expect(reply(), 226)
    }

    private fun connect(p: Int) = Socket().apply {
        connect(InetSocketAddress(host, p), timeoutMs)
        soTimeout = timeoutMs
    }

    private fun command(line: String): Pair<Int, String> {
        val out = socket!!.getOutputStream()
        out.write("$line\r\n".toByteArray(Charsets.UTF_8))
        out.flush()
        return reply()
    }

    /** يدعم الردود متعددة الأسطر ("230-..." حتى "230 ..."). */
    private fun reply(): Pair<Int, String> {
        val first = reader.readLine() ?: throw IOException("FTP connection closed")
        val code = first.take(3).toIntOrNull() ?: throw IOException("Bad FTP reply")
        var line: String = first
        if (first.getOrNull(3) == '-') {
            while (!line.startsWith("$code ")) line = reader.readLine() ?: throw IOException("FTP connection closed")
        }
        return code to line.drop(4)
    }

    private fun expect(reply: Pair<Int, String>, code: Int) {
        if (reply.first != code) throw IOException("FTP ${reply.first} ${reply.second}")
    }

    override fun close() {
        runCatching { socket?.getOutputStream()?.write("QUIT\r\n".toByteArray()) }
        runCatching { socket?.close() }
    }
}
