package ps.mgtik.hotspot.discovery.id

import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL

/**
 * HTTP fingerprint (منفذ واحد، HTTP فقط): طلب GET واحد للصفحة الرئيسية، بلا مصادقة، بلا متابعة للتحويلات، بحجم محدود.
 * يقرأ ما يعلنه الجهاز علناً: Server وX-Powered-By وrealm (من WWW-Authenticate) وعنوان الصفحة.
 * 401/403 ⇒ AUTH_REJECTED (مشاهَدة فقط؛ لا تُجرَّب بيانات دخول أبداً). HTTPS غير منفّذ في هذه النسخة.
 */
class HttpProbe : IdentificationProbe {
    override val protocol = "HTTP"

    override fun probe(target: ProbeTarget): ProbeResult = guarded(protocol, EvSource.HTTP) {
        val c = URL("http://${target.ip}:${target.httpPort}/").openConnection() as HttpURLConnection
        c.connectTimeout = target.timeoutMs; c.readTimeout = target.timeoutMs; c.instanceFollowRedirects = false; c.requestMethod = "GET"
        c.setRequestProperty("User-Agent", "MGTik-Discovery/1"); c.setRequestProperty("Accept", "text/html")
        try {
            val code = try { c.responseCode } catch (e: ConnectException) {
                return@guarded ProbeResult(protocol, EvSource.HTTP, Outcome.NOT_SUPPORTED, detail = "connection refused (no web service on port)")
            } catch (e: SocketTimeoutException) {
                return@guarded ProbeResult(protocol, EvSource.HTTP, Outcome.TIMEOUT, detail = "no response (filtered or slow)")
            }
            val facts = ArrayList<Fact>()
            c.getHeaderField("Server")?.let { facts += Fact(Field.FIRMWARE, it.take(200), FactStatus.DIRECT, EvSource.HTTP, raw = "Server: $it") }
            c.getHeaderField("X-Powered-By")?.let { facts += Fact(Field.SERVICES, "x-powered-by=${it.take(100)}", FactStatus.DIRECT, EvSource.HTTP) }
            c.getHeaderField("WWW-Authenticate")?.let { h ->
                Regex("realm=\"?([^\",]+)").find(h)?.groupValues?.get(1)?.let { facts += Fact(Field.SERVICES, "http-realm=$it", FactStatus.DIRECT, EvSource.HTTP) }
            }
            val body = try {
                (if (code >= 400) c.errorStream else c.inputStream)?.use { input ->
                    // InputStream.readNBytes is unavailable on older Android API levels.
                    // Read at most 16 KiB without relying on that newer platform method.
                    val buffer = ByteArray(2 * 1024)
                    val output = java.io.ByteArrayOutputStream(16 * 1024)
                    var remaining = 16 * 1024
                    while (remaining > 0) {
                        val count = input.read(buffer, 0, minOf(buffer.size, remaining))
                        if (count <= 0) break
                        output.write(buffer, 0, count)
                        remaining -= count
                    }
                    output.toByteArray().toString(Charsets.ISO_8859_1)
                } ?: ""
            } catch (_: java.io.IOException) { "" }
            Regex("<title[^>]*>([^<]{1,120})</title>", RegexOption.IGNORE_CASE).find(body)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }
                ?.let { facts += Fact(Field.SERVICES, "http-title=$it", FactStatus.DIRECT, EvSource.HTTP) }
            facts += Fact(Field.SERVICES, "http-port=${target.httpPort}", FactStatus.DIRECT, EvSource.HTTP)
            facts += Fact(Field.SERVICES, "http-status=$code", FactStatus.DIRECT, EvSource.HTTP)
            val outcome = if (code == 401 || code == 403) Outcome.AUTH_REJECTED else Outcome.SUCCESS
            ProbeResult(protocol, EvSource.HTTP, outcome, facts, detail = if (outcome == Outcome.AUTH_REJECTED) "HTTP $code — no credentials attempted" else "HTTP $code")
        } finally { c.disconnect() }
    }
}
