package ps.mgtik.hotspot.discovery

import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import kotlin.concurrent.thread

/** خادم HTTP صغير للاختبارات على loopback؛ حزمة com.sun.net.httpserver غير متاحة عند ترجمة اختبارات أندرويد. */
internal class TestHttpServer(private val handler: (TestExchange) -> Unit) {
    private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    val port: Int get() = socket.localPort

    init {
        thread(isDaemon = true) {
            while (!socket.isClosed) {
                try { socket.accept().use { serve(it) } } catch (_: java.io.IOException) {}
            }
        }
    }

    private fun serve(client: Socket) {
        client.soTimeout = 5_000
        val input = client.getInputStream().bufferedReader(Charsets.ISO_8859_1)
        val requestLine = input.readLine() ?: return
        while (!input.readLine().isNullOrEmpty()) { /* تُقرأ الترويسات كلها قبل الرد */ }
        val exchange = TestExchange(URI(requestLine.split(' ')[1]))
        handler(exchange)
        val body = exchange.responseBody.toByteArray()
        val head = buildString {
            append("HTTP/1.1 ${exchange.status} Test\r\n")
            exchange.responseHeaders.all.forEach { (name, value) -> append("$name: $value\r\n") }
            append("Content-Length: ${body.size}\r\nConnection: close\r\n\r\n")
        }
        client.getOutputStream().apply { write(head.toByteArray(Charsets.ISO_8859_1)); write(body); flush() }
    }

    fun stop() = socket.close()
}

internal class TestHeaders {
    val all = mutableListOf<Pair<String, String>>()
    fun add(name: String, value: String) { all += name to value }
}

internal class TestExchange(val requestURI: URI) {
    var status = 500
        private set
    val responseHeaders = TestHeaders()
    val responseBody = ByteArrayOutputStream()
    fun sendResponseHeaders(code: Int, @Suppress("UNUSED_PARAMETER") length: Long) { status = code }
}
