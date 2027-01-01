package ps.mgtik.hotspot.discovery.id

import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.PortUnreachableException
import java.net.SocketTimeoutException

/** DNS wire format (RFC 1035) بالقدر اللازم لـ mDNS: بناء استعلام PTR وفك الإجابات مع ضغط الأسماء. */
internal object Dns {
    data class Record(val name: String, val type: Int, val data: String)

    fun query(name: String, type: Int = 12, unicastResponse: Boolean = true): ByteArray {
        val o = ByteArrayOutputStream()
        listOf(0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0).forEach { o.write(it) } // id=0, flags=0, qd=1
        name.trimEnd('.').split('.').forEach { l -> val b = l.toByteArray(); o.write(b.size); o.write(b) }
        o.write(0); o.write(type shr 8); o.write(type and 0xff)
        val cls = if (unicastResponse) 0x8001 else 0x0001
        o.write(cls shr 8); o.write(cls and 0xff)
        return o.toByteArray()
    }

    private fun readName(m: ByteArray, start: Int, depth: Int = 0): Pair<String, Int> {
        if (depth > 8) throw IllegalArgumentException("name loop")
        val sb = StringBuilder(); var i = start; var end = -1
        while (true) {
            if (i >= m.size) throw IllegalArgumentException("truncated name")
            val l = m[i].toInt() and 0xff
            when {
                l == 0 -> { if (end < 0) end = i + 1; break }
                l and 0xC0 == 0xC0 -> {
                    if (i + 1 >= m.size) throw IllegalArgumentException("truncated pointer")
                    val ptr = ((l and 0x3f) shl 8) or (m[i + 1].toInt() and 0xff)
                    if (end < 0) end = i + 2
                    sb.append(readName(m, ptr, depth + 1).first); break
                }
                else -> { if (i + 1 + l > m.size) throw IllegalArgumentException("truncated label"); sb.append(String(m, i + 1, l, Charsets.UTF_8)).append('.'); i += 1 + l }
            }
        }
        return sb.toString().trimEnd('.') to end
    }

    /** يفك كل سجلات الأقسام (answer/authority/additional). A وPTR وSRV وTXT وAAAA؛ غيرها تُتجاوز. */
    fun parse(m: ByteArray): List<Record> {
        if (m.size < 12) throw IllegalArgumentException("short")
        fun u16(i: Int) = ((m[i].toInt() and 0xff) shl 8) or (m[i + 1].toInt() and 0xff)
        val qd = u16(4); val rr = u16(6) + u16(8) + u16(10)
        var i = 12
        repeat(qd) { i = readName(m, i).second + 4 }
        val out = ArrayList<Record>()
        repeat(rr) {
            val (name, ni) = readName(m, i); i = ni
            if (i + 10 > m.size) throw IllegalArgumentException("truncated rr")
            val type = u16(i); val rdlen = u16(i + 8); i += 10
            if (i + rdlen > m.size) throw IllegalArgumentException("truncated rdata")
            val data = when (type) {
                12 -> readName(m, i).first
                1 -> if (rdlen == 4) (0 until 4).joinToString(".") { (m[i + it].toInt() and 0xff).toString() } else ""
                28 -> "ipv6"
                33 -> if (rdlen >= 7) "${u16(i + 4)} ${readName(m, i + 6).first}" else ""
                16 -> { val sb = ArrayList<String>(); var j = i; while (j < i + rdlen) { val l = m[j].toInt() and 0xff; if (j + 1 + l > i + rdlen) break; sb += String(m, j + 1, l, Charsets.UTF_8); j += 1 + l }; sb.joinToString(" | ") }
                else -> ""
            }
            out += Record(name, type, data); i += rdlen
        }
        return out
    }
}

/**
 * mDNS/Bonjour: استعلام أحادي الإرسال إلى منفذ 5353 للجهاز عن `_services._dns-sd._udp.local` (قائمة الخدمات المعلنة)،
 * فإن أجاب استعلم عن كل نوع خدمة. كثير من الأجهزة لا تجيب على الاستعلام أحادي الإرسال: المهلة لا تعني «لا خدمات».
 * التحقق: تُقبل الإجابة فقط من عنوان الهدف نفسه (المقبس متصل به).
 */
class MdnsProbe : IdentificationProbe {
    override val protocol = "mDNS"

    override fun probe(target: ProbeTarget): ProbeResult = guarded(protocol, EvSource.MDNS) {
        val services = LinkedHashSet<String>(); val hosts = LinkedHashSet<String>(); val txt = ArrayList<String>()
        try {
            DatagramSocket().use { s ->
                s.soTimeout = target.timeoutMs
                s.connect(InetAddress.getByName(target.ip), target.mdnsPort)
                fun ask(name: String) {
                    val q = Dns.query(name); s.send(DatagramPacket(q, q.size))
                    val buf = ByteArray(9000); val p = DatagramPacket(buf, buf.size); s.receive(p)
                    for (r in Dns.parse(buf.copyOf(p.length))) when (r.type) {
                        12 -> if (r.name.equals("_services._dns-sd._udp.local", true)) services += r.data else hosts += r.data.substringBefore("._")
                        33 -> hosts += r.name.substringBefore("._")
                        16 -> if (r.data.isNotBlank()) txt += r.data
                        1 -> if (r.name.endsWith(".local")) hosts += r.name.removeSuffix(".local")
                    }
                }
                ask("_services._dns-sd._udp.local")
                for (svc in services.toList().take(6)) try { ask(svc) } catch (_: SocketTimeoutException) { /* بقية الخدمات اختيارية */ }
            }
        } catch (e: SocketTimeoutException) {
            if (services.isEmpty()) return@guarded ProbeResult(protocol, EvSource.MDNS, Outcome.TIMEOUT, detail = "no unicast mDNS reply")
        } catch (e: PortUnreachableException) {
            return@guarded ProbeResult(protocol, EvSource.MDNS, Outcome.NOT_SUPPORTED, detail = "port unreachable")
        } catch (e: IllegalArgumentException) {
            return@guarded ProbeResult(protocol, EvSource.MDNS, Outcome.ERROR, detail = "invalid reply: ${e.message}")
        }
        val facts = ArrayList<Fact>()
        if (services.isNotEmpty()) facts += Fact(Field.SERVICES, services.joinToString(","), FactStatus.DIRECT, EvSource.MDNS)
        hosts.firstOrNull { it.isNotBlank() }?.let { facts += Fact(Field.HOSTNAME, it, FactStatus.DIRECT, EvSource.MDNS) }
        txt.take(5).forEach { facts += Fact(Field.SERVICES, "txt:${it.take(160)}", FactStatus.DIRECT, EvSource.MDNS) }
        if (facts.isEmpty()) ProbeResult(protocol, EvSource.MDNS, Outcome.NOT_SUPPORTED, detail = "replied without services")
        else ProbeResult(protocol, EvSource.MDNS, Outcome.SUCCESS, facts)
    }
}
