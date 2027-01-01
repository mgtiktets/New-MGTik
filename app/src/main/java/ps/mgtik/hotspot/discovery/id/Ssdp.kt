package ps.mgtik.hotspot.discovery.id

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.PortUnreachableException
import java.net.SocketTimeoutException
import java.net.URL

internal object UpnpXml {
    /** استخراج بسيط بلا اعتماد على محلل XML (آمن: لا كيانات خارجية). أول ظهور للوسم، مع فك الكيانات الأساسية. */
    fun tag(xml: String, name: String): String? {
        val m = Regex("<$name(?:\\s[^>]*)?>\\s*([^<]*?)\\s*</$name>", RegexOption.IGNORE_CASE).find(xml) ?: return null
        return m.groupValues[1].replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").trim().ifEmpty { null }
    }
}

/**
 * SSDP/UPnP: M-SEARCH أحادي الإرسال إلى الجهاز، ثم قراءة وصف الجهاز من LOCATION.
 * أمان: لا يُجلب LOCATION إلا إن كان مضيفه **هو عنوان الهدف نفسه** (منع توجيه الطلب إلى مضيف آخر)، وبحجم محدود.
 */
class SsdpProbe : IdentificationProbe {
    override val protocol = "SSDP"

    override fun probe(target: ProbeTarget): ProbeResult = guarded(protocol, EvSource.SSDP) {
        val msg = ("M-SEARCH * HTTP/1.1\r\nHOST: ${target.ip}:${target.ssdpPort}\r\nMAN: \"ssdp:discover\"\r\nMX: 1\r\nST: upnp:rootdevice\r\n\r\n").toByteArray()
        val headers: Map<String, String>
        DatagramSocket().use { s ->
            s.soTimeout = target.timeoutMs
            s.connect(InetAddress.getByName(target.ip), target.ssdpPort)
            try {
                s.send(DatagramPacket(msg, msg.size))
                val buf = ByteArray(2048); val p = DatagramPacket(buf, buf.size); s.receive(p)
                headers = parseHeaders(String(buf, 0, p.length, Charsets.ISO_8859_1))
            } catch (e: SocketTimeoutException) {
                return@guarded ProbeResult(protocol, EvSource.SSDP, Outcome.TIMEOUT, detail = "no M-SEARCH reply")
            } catch (e: PortUnreachableException) {
                return@guarded ProbeResult(protocol, EvSource.SSDP, Outcome.NOT_SUPPORTED, detail = "port unreachable")
            }
        }
        val facts = ArrayList<Fact>()
        headers["server"]?.let { facts += Fact(Field.FIRMWARE, it.take(200), FactStatus.DIRECT, EvSource.SSDP, raw = "SERVER: $it") }
        val loc = headers["location"]
        var detail: String? = null
        if (loc != null) {
            val u = runCatching { URL(loc) }.getOrNull()
            if (u == null || u.protocol != "http" || u.host != target.ip) detail = "LOCATION ignored (not the target host)"
            else try {
                val xml = fetch(u, target.timeoutMs)
                UpnpXml.tag(xml, "manufacturer")?.let { facts += Fact(Field.VENDOR, it, FactStatus.DIRECT, EvSource.SSDP) }
                UpnpXml.tag(xml, "modelName")?.let { facts += Fact(Field.MODEL, it, FactStatus.DIRECT, EvSource.SSDP) }
                UpnpXml.tag(xml, "modelNumber")?.let { facts += Fact(Field.SERVICES, "upnp:modelNumber=$it", FactStatus.DIRECT, EvSource.SSDP) }
                UpnpXml.tag(xml, "friendlyName")?.let { facts += Fact(Field.HOSTNAME, it, FactStatus.DIRECT, EvSource.SSDP) }
                UpnpXml.tag(xml, "deviceType")?.let { facts += Fact(Field.SERVICES, "upnp:deviceType=$it", FactStatus.DIRECT, EvSource.SSDP) }
                UpnpXml.tag(xml, "modelDescription")?.let { facts += Fact(Field.SERVICES, "upnp:modelDescription=$it", FactStatus.DIRECT, EvSource.SSDP) }
            } catch (e: java.io.IOException) { detail = "description fetch failed: ${e.javaClass.simpleName}" }
        }
        headers["st"]?.let { facts += Fact(Field.SERVICES, "ssdp:st=$it", FactStatus.DIRECT, EvSource.SSDP) }
        ProbeResult(protocol, EvSource.SSDP, Outcome.SUCCESS, facts, detail = detail ?: headers["location"]?.let { "location=$it" })
    }

    private fun parseHeaders(text: String): Map<String, String> =
        text.split("\r\n").drop(1).mapNotNull { l -> l.indexOf(':').takeIf { it > 0 }?.let { l.substring(0, it).trim().lowercase() to l.substring(it + 1).trim() } }.toMap()

    private fun fetch(u: URL, timeout: Int): String {
        val c = u.openConnection() as HttpURLConnection
        c.connectTimeout = timeout; c.readTimeout = timeout; c.instanceFollowRedirects = false; c.requestMethod = "GET"
        try {
            if (c.responseCode != 200) throw java.io.IOException("HTTP ${c.responseCode}")
            return c.inputStream.use { it.readNBytes(64 * 1024) }.toString(Charsets.UTF_8)
        } finally { c.disconnect() }
    }
}
