package ps.mgtik.hotspot.discovery.id

import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.PortUnreachableException
import java.net.SocketTimeoutException

/** BER/SNMP minimal GET implementation for SNMPv2c. SNMPv3 authPriv is implemented separately in [SnmpV3Probe]. No SET or table walk. */
internal object Ber {
    fun len(n: Int): ByteArray = when {
        n < 0x80 -> byteArrayOf(n.toByte())
        n < 0x100 -> byteArrayOf(0x81.toByte(), n.toByte())
        else -> byteArrayOf(0x82.toByte(), (n shr 8).toByte(), n.toByte())
    }
    fun tlv(tag: Int, body: ByteArray): ByteArray = byteArrayOf(tag.toByte()) + len(body.size) + body
    fun int(v: Int): ByteArray {
        var b = ByteArray(4) { ((v shr (24 - 8 * it)) and 0xff).toByte() }
        while (b.size > 1 && ((b[0] == 0.toByte() && b[1] >= 0) || (b[0] == 0xff.toByte() && b[1] < 0))) b = b.copyOfRange(1, b.size)
        return tlv(0x02, b)
    }
    fun str(s: ByteArray) = tlv(0x04, s)
    fun oid(dotted: String): ByteArray {
        val p = dotted.split(".").map { it.toLong() }
        val out = ByteArrayOutputStream(); out.write((p[0] * 40 + p[1]).toInt())
        for (v in p.drop(2)) {
            val parts = ArrayList<Int>(); var x = v; parts += (x and 0x7f).toInt(); x = x shr 7
            while (x > 0) { parts += ((x and 0x7f) or 0x80).toInt(); x = x shr 7 }
            parts.reversed().forEach { out.write(it) }
        }
        return tlv(0x06, out.toByteArray())
    }
    fun seq(vararg parts: ByteArray) = tlv(0x30, parts.fold(ByteArray(0)) { a, b -> a + b })

    class Node(val tag: Int, val body: ByteArray) {
        fun children(): List<Node> = parse(body)
    }

    fun parse(b: ByteArray): List<Node> {
        val out = ArrayList<Node>(); var i = 0
        while (i < b.size) {
            if (i + 2 > b.size) throw IllegalArgumentException("truncated")
            val tag = b[i].toInt() and 0xff; i++
            var l = b[i].toInt() and 0xff; i++
            if (l >= 0x80) {
                val n = l and 0x7f; if (n == 0 || n > 3 || i + n > b.size) throw IllegalArgumentException("bad length")
                l = 0; repeat(n) { l = (l shl 8) or (b[i].toInt() and 0xff); i++ }
            }
            if (l < 0 || i + l > b.size) throw IllegalArgumentException("truncated")
            out += Node(tag, b.copyOfRange(i, i + l)); i += l
        }
        return out
    }

    fun decodeOid(body: ByteArray): String {
        if (body.isEmpty()) return ""
        val sb = StringBuilder(); sb.append((body[0].toInt() and 0xff) / 40).append('.').append((body[0].toInt() and 0xff) % 40)
        var v = 0L
        for (k in 1 until body.size) { val x = body[k].toInt() and 0xff; v = (v shl 7) or (x and 0x7f).toLong(); if (x and 0x80 == 0) { sb.append('.').append(v); v = 0 } }
        return sb.toString()
    }
    fun decodeInt(body: ByteArray): Long { var v = if (body.isNotEmpty() && body[0] < 0) -1L else 0L; body.forEach { v = (v shl 8) or (it.toLong() and 0xff) }; return v }
}

object Snmp {
    const val SYS_DESCR = "1.3.6.1.2.1.1.1.0"
    const val SYS_OBJECT_ID = "1.3.6.1.2.1.1.2.0"
    const val SYS_NAME = "1.3.6.1.2.1.1.5.0"

    internal fun buildGet(community: String, requestId: Int, oids: List<String>): ByteArray {
        val vbs = Ber.seq(*oids.map { Ber.seq(Ber.oid(it), byteArrayOf(0x05, 0x00)) }.toTypedArray())
        val pdu = Ber.tlv(0xA0, Ber.int(requestId) + Ber.int(0) + Ber.int(0) + vbs)
        return Ber.seq(Ber.int(1), Ber.str(community.toByteArray(Charsets.ISO_8859_1)), pdu) // version 1 = v2c
    }

    /** يعيد oid→قيمة نصية، أو يرمي عند رد غير صالح/خطأ SNMP. noSuchObject/noSuchInstance تُهمل. */
    internal fun parseResponse(data: ByteArray, expectedId: Int): Map<String, String> {
        val msg = Ber.parse(data).singleOrNull()?.takeIf { it.tag == 0x30 } ?: throw IllegalArgumentException("not snmp")
        val parts = msg.children()
        val pdu = parts.getOrNull(2)?.takeIf { it.tag == 0xA2 } ?: throw IllegalArgumentException("not a response pdu")
        val f = pdu.children()
        if (Ber.decodeInt(f[0].body).toInt() != expectedId) throw IllegalArgumentException("request id mismatch")
        val err = Ber.decodeInt(f[1].body)
        if (err != 0L) throw SnmpError(err.toInt())
        val res = LinkedHashMap<String, String>()
        for (vb in f[3].children()) {
            val (o, v) = vb.children().let { it[0] to it[1] }
            val text = when (v.tag) {
                0x04 -> String(v.body, Charsets.ISO_8859_1).filter { it == '\n' || it == '\t' || it >= ' ' }
                0x06 -> Ber.decodeOid(v.body)
                0x02, 0x41, 0x42, 0x43, 0x46 -> Ber.decodeInt(v.body).toString()
                else -> null // NULL / noSuchObject(0x80) / noSuchInstance(0x81) / endOfMibView(0x82)
            }
            if (text != null) res[Ber.decodeOid(o.body)] = text
        }
        return res
    }

    class SnmpError(val status: Int) : Exception("snmp error-status=$status")
}

/**
 * SNMPv2c GET لـ sysDescr/sysObjectID/sysName **بمجتمع (community) قدّمه المستخدم فقط** — لا تخمين ولا قاموس كلمات.
 * بلا community ⇒ SKIPPED. مهلة SNMP v2c لا تميّز بين «غير مدعوم» و«community خاطئ»؛ تُعلَن كمهلة لا كرفض.
 * SNMPv3 authPriv منفّذ بصورة مستقلة في [SnmpV3Probe] ويستخدم بيانات اعتماد مؤقتة مقدمة من المستخدم.
 */
class SnmpProbe : IdentificationProbe {
    override val protocol = "SNMP"
    override fun probe(target: ProbeTarget): ProbeResult = guarded(protocol, EvSource.SNMP) {
        val community = target.snmpCommunity?.takeIf { it.isNotEmpty() }
            ?: return@guarded ProbeResult(protocol, EvSource.SNMP, Outcome.SKIPPED, detail = "no user-provided community")
        val id = (System.nanoTime() and 0x3fffffff).toInt()
        val req = Snmp.buildGet(community, id, listOf(Snmp.SYS_DESCR, Snmp.SYS_OBJECT_ID, Snmp.SYS_NAME))
        DatagramSocket().use { s ->
            s.soTimeout = target.timeoutMs
            s.connect(InetAddress.getByName(target.ip), target.snmpPort)
            try {
                s.send(DatagramPacket(req, req.size))
                val buf = ByteArray(4096); val p = DatagramPacket(buf, buf.size)
                s.receive(p)
                val vals = try { Snmp.parseResponse(buf.copyOf(p.length), id) }
                    catch (e: Snmp.SnmpError) { return@guarded ProbeResult(protocol, EvSource.SNMP, Outcome.AUTH_REJECTED, detail = e.message) }
                    catch (e: IllegalArgumentException) { return@guarded ProbeResult(protocol, EvSource.SNMP, Outcome.ERROR, detail = "invalid reply: ${e.message}") }
                val facts = ArrayList<Fact>()
                vals[Snmp.SYS_NAME]?.takeIf { it.isNotBlank() }?.let { facts += Fact(Field.HOSTNAME, it, FactStatus.DIRECT, EvSource.SNMP) }
                vals[Snmp.SYS_DESCR]?.takeIf { it.isNotBlank() }?.let { facts += Fact(Field.FIRMWARE, it.lineSequence().first().take(200), FactStatus.DIRECT, EvSource.SNMP, raw = it.take(500)) }
                vals[Snmp.SYS_OBJECT_ID]?.let { facts += Fact(Field.SERVICES, "sysObjectID=$it", FactStatus.DIRECT, EvSource.SNMP) }
                if (facts.isEmpty()) ProbeResult(protocol, EvSource.SNMP, Outcome.NOT_SUPPORTED, detail = "empty system group")
                else ProbeResult(protocol, EvSource.SNMP, Outcome.SUCCESS, facts)
            } catch (e: SocketTimeoutException) {
                ProbeResult(protocol, EvSource.SNMP, Outcome.TIMEOUT, detail = "no reply (unsupported, filtered, or wrong community)")
            } catch (e: PortUnreachableException) {
                ProbeResult(protocol, EvSource.SNMP, Outcome.NOT_SUPPORTED, detail = "port unreachable")
            }
        }
    }
}
