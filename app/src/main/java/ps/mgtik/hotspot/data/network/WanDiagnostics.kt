package ps.mgtik.hotspot.data.network

import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.async
import ps.mgtik.hotspot.domain.network.IspIdentity
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.Json
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import ps.mgtik.hotspot.domain.network.DnsPacket
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URL
import javax.inject.Inject
import kotlin.random.Random

data class DnsResult(val answered: Boolean, val millis: Long, val rcode: Int?)

data class DownloadResult(val bytes: Long, val millis: Long)

/** فحوص من جهة الهاتف: تصف المسار من الهاتف عبر الراوتر، لا من الراوتر نفسه. */
class WanDiagnostics @Inject constructor() {

    /** استعلام لاسم عشوائي حتى لا يُجاب من الذاكرة المؤقتة. بلا رد خلال 3 ثوانٍ = answered=false. */
    suspend fun dns(server: String): DnsResult = withContext(Dispatchers.IO) {
        val id = Random.nextInt(1, 0xFFFF)
        val query = DnsPacket.query(id, "mgtik-${Random.nextInt(1_000_000)}.example.com")
        val started = System.nanoTime()
        fun elapsed() = (System.nanoTime() - started) / 1_000_000
        try {
            DatagramSocket().use { socket ->
                socket.soTimeout = 3_000
                // connect يقبل الرد من الخادم المسؤول فقط
                socket.connect(InetSocketAddress(InetAddress.getByName(server), 53))
                socket.send(DatagramPacket(query, query.size))
                val buffer = ByteArray(512)
                val reply = DatagramPacket(buffer, buffer.size)
                socket.receive(reply)
                val rcode = DnsPacket.responseCode(id, buffer, reply.length)
                DnsResult(rcode != null && DnsPacket.answered(rcode), elapsed(), rcode)
            }
        } catch (e: java.io.IOException) {
            DnsResult(false, elapsed(), null)
        }
    }

    /** زمن استجابة HTTPS لنفس خادم القياس: وسيط ثلاث محاولات على اتصال مفتوح. null إن تعذّر. */
    suspend fun latency(): Long? = withContext(Dispatchers.IO) {
        try {
            val samples = (0..3).map {
                ensureActive()
                val c = URL("https://speed.cloudflare.com/__down?bytes=0").openConnection() as HttpURLConnection
                c.connectTimeout = 5_000
                c.readTimeout = 5_000
                val started = System.nanoTime()
                check(c.responseCode == 200)
                c.inputStream.use { it.readBytes() }
                (System.nanoTime() - started) / 1_000_000
            }
            samples.drop(1).sorted()[1] // الأولى تشمل فتح الاتصال
        } catch (e: java.io.IOException) {
            null
        } catch (e: IllegalStateException) {
            null
        }
    }

    /** هوية المزود من ipwho.is. بلا [ip] = المسار الذي يخرج منه الهاتف الآن. null عند التعذّر. */
    suspend fun identity(ip: String? = null): IspIdentity? = withContext(Dispatchers.IO) {
        var connection: HttpURLConnection? = null
        try {
            val c = URL("https://ipwho.is/${ip.orEmpty()}").openConnection() as HttpURLConnection
            connection = c
            c.connectTimeout = 6_000
            c.readTimeout = 6_000
            if (c.responseCode != 200) return@withContext null
            val json = Json.parseToJsonElement(c.inputStream.use { it.readBytes() }.decodeToString()) as? JsonObject
                ?: return@withContext null
            fun JsonObject.text(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
            if (json.text("success") == "false") return@withContext null
            val net = json["connection"] as? JsonObject
            IspIdentity(
                ip = json.text("ip") ?: return@withContext null,
                isp = net?.text("isp") ?: net?.text("org"),
                asn = net?.text("asn")?.toLongOrNull(),
                city = json.text("city"),
                country = json.text("country")
            )
        } catch (e: java.io.IOException) {
            null
        } catch (e: kotlinx.serialization.SerializationException) {
            null
        } finally {
            connection?.disconnect()
        }
    }

    /** عنوان IPv4 للموقع كما يحلّه الهاتف. null عند التعذّر. */
    suspend fun resolve(host: String): String? = withContext(Dispatchers.IO) {
        try {
            InetAddress.getAllByName(host).firstOrNull { it is java.net.Inet4Address }?.hostAddress
        } catch (e: java.net.UnknownHostException) {
            null
        }
    }

    /** عدة اتصالات معاً؛ البايتات مجموعها والمدة أطولها. null إن فشلت كلها. */
    suspend fun parallel(streams: Int, one: suspend () -> DownloadResult?): DownloadResult? = coroutineScope {
        val done = (1..streams).map { async { one() } }.awaitAll().filterNotNull()
        if (done.isEmpty()) null else DownloadResult(done.sumOf { it.bytes }, done.maxOf { it.millis })
    }

    /** رفع محدود (2MB). null عند التعذّر. */
    suspend fun upload(bytes: Int = 2_000_000): DownloadResult? = withContext(Dispatchers.IO) {
        var connection: HttpURLConnection? = null
        try {
            val c = URL("https://speed.cloudflare.com/__up").openConnection() as HttpURLConnection
            connection = c
            c.connectTimeout = 8_000
            c.readTimeout = 15_000
            c.requestMethod = "POST"
            c.doOutput = true
            c.setFixedLengthStreamingMode(bytes)
            val chunk = ByteArray(16 * 1024)
            val started = System.nanoTime()
            c.outputStream.use { out ->
                var sent = 0
                while (sent < bytes) {
                    ensureActive()
                    val n = minOf(chunk.size, bytes - sent)
                    out.write(chunk, 0, n)
                    sent += n
                    check(System.nanoTime() - started < 20_000_000_000L)
                }
            }
            if (c.responseCode != 200) return@withContext null
            DownloadResult(bytes.toLong(), (System.nanoTime() - started) / 1_000_000)
        } catch (e: java.io.IOException) {
            null
        } catch (e: IllegalStateException) {
            null
        } finally {
            connection?.disconnect()
        }
    }

    /** تنزيل محدود الحجم والمدة (10MB، 20 ثانية). null عند تعذّر الاتصال. */
    suspend fun download(bytes: Long = 10_000_000): DownloadResult? = withContext(Dispatchers.IO) {
        var connection: HttpURLConnection? = null
        try {
            val open = URL("https://speed.cloudflare.com/__down?bytes=$bytes").openConnection() as HttpURLConnection
            connection = open
            open.connectTimeout = 8_000
            open.readTimeout = 8_000
            if (open.responseCode != 200) return@withContext null
            val started = System.nanoTime()
            var total = 0L
            val buffer = ByteArray(64 * 1024)
            open.inputStream.use { input ->
                while (System.nanoTime() - started < 20_000_000_000L) {
                    ensureActive()
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                }
            }
            DownloadResult(total, (System.nanoTime() - started) / 1_000_000)
        } catch (e: CancellationException) {
            throw e
        } catch (e: java.io.IOException) {
            null
        } finally {
            connection?.disconnect()
        }
    }
}
