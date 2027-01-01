package ps.mgtik.hotspot.discovery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.discovery.id.Ber
import ps.mgtik.hotspot.discovery.id.Dns
import ps.mgtik.hotspot.discovery.id.EvSource
import ps.mgtik.hotspot.discovery.id.Field
import ps.mgtik.hotspot.discovery.id.HttpProbe
import ps.mgtik.hotspot.discovery.id.MdnsProbe
import ps.mgtik.hotspot.discovery.id.Outcome
import ps.mgtik.hotspot.discovery.id.ProbeTarget
import ps.mgtik.hotspot.discovery.id.Snmp
import ps.mgtik.hotspot.discovery.id.SnmpProbe
import ps.mgtik.hotspot.discovery.id.SsdpProbe
import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket

/**
 * اختبارات على مقابس حقيقية على loopback (وكلاء/خوادم وهمية في الاختبار). تثبت صحة الترميز وفكّه وتمييز النتائج،
 * ولا تثبت أن أي جهاز حقيقي يستجيب؛ هذا في اختبارات الأجهزة (مهمة 10).
 */
class ProbesTest {
    private fun udpAgent(handler: (ByteArray) -> ByteArray?): Pair<DatagramSocket, Thread> {
        val s = DatagramSocket(0, java.net.InetAddress.getByName("127.0.0.1"))
        val t = Thread {
            try {
                val buf = ByteArray(4096); val p = DatagramPacket(buf, buf.size); s.receive(p)
                handler(buf.copyOf(p.length))?.let { s.send(DatagramPacket(it, it.size, p.socketAddress)) }
            } catch (_: Exception) {}
        }.also { it.isDaemon = true; it.start() }
        return s to t
    }
    private fun closedUdpPort(): Int = DatagramSocket(0).use { it.localPort }

    // ───── SNMP ─────
    private fun snmpReply(req: ByteArray, community: String, vars: Map<String, ByteArray>, errStatus: Int = 0): ByteArray {
        val pdu = Ber.parse(req)[0].children()[2].children()
        val id = Ber.decodeInt(pdu[0].body).toInt()
        val vbs = Ber.seq(*vars.map { (o, v) -> Ber.seq(Ber.oid(o), v) }.toTypedArray())
        return Ber.seq(Ber.int(1), Ber.str(community.toByteArray()), Ber.tlv(0xA2, Ber.int(id) + Ber.int(errStatus) + Ber.int(0) + vbs))
    }

    @Test fun `snmp success parses sysDescr sysName and objectId`() {
        val (s, _) = udpAgent { r -> snmpReply(r, "pub", mapOf(
            Snmp.SYS_DESCR to Ber.str("RouterOS RB760iGS\nline2".toByteArray()), Snmp.SYS_OBJECT_ID to Ber.tlv(0x06, Ber.oid("1.3.6.1.4.1.14988.1").drop(2).toByteArray()),
            Snmp.SYS_NAME to Ber.str("gw".toByteArray()))) }
        val r = SnmpProbe().probe(ProbeTarget("127.0.0.1", 2000, snmpCommunity = "pub", snmpPort = s.localPort))
        assertEquals(Outcome.SUCCESS, r.outcome)
        assertEquals("gw", r.facts.first { it.field == Field.HOSTNAME }.value)
        assertEquals("RouterOS RB760iGS", r.facts.first { it.field == Field.FIRMWARE }.value)
        assertTrue(r.facts.any { it.value == "sysObjectID=1.3.6.1.4.1.14988.1" })
        assertTrue(r.facts.all { it.source == EvSource.SNMP })
    }

    @Test fun `snmp without user community is skipped and sends nothing`() {
        var received = false
        val (s, _) = udpAgent { received = true; null }
        val r = SnmpProbe().probe(ProbeTarget("127.0.0.1", 300, snmpCommunity = null, snmpPort = s.localPort))
        Thread.sleep(150)
        assertEquals(Outcome.SKIPPED, r.outcome); assertEquals(false, received)
    }

    @Test fun `snmp silence is timeout and closed port is not supported`() {
        val (s, _) = udpAgent { null }
        assertEquals(Outcome.TIMEOUT, SnmpProbe().probe(ProbeTarget("127.0.0.1", 400, snmpCommunity = "x", snmpPort = s.localPort)).outcome)
        assertEquals(Outcome.NOT_SUPPORTED, SnmpProbe().probe(ProbeTarget("127.0.0.1", 1500, snmpCommunity = "x", snmpPort = closedUdpPort())).outcome)
    }

    @Test fun `snmp error status is auth rejected and garbage reply is error`() {
        val (s1, _) = udpAgent { r -> snmpReply(r, "x", emptyMap(), errStatus = 16) }
        assertEquals(Outcome.AUTH_REJECTED, SnmpProbe().probe(ProbeTarget("127.0.0.1", 1500, snmpCommunity = "x", snmpPort = s1.localPort)).outcome)
        val (s2, _) = udpAgent { byteArrayOf(1, 2, 3, 4) }
        assertEquals(Outcome.ERROR, SnmpProbe().probe(ProbeTarget("127.0.0.1", 1500, snmpCommunity = "x", snmpPort = s2.localPort)).outcome)
    }

    @Test fun `ber round trips integers and oids including long forms`() {
        for (v in listOf(0, 1, 127, 128, 255, 256, 65535, 70000, 2_000_000_000)) assertEquals(v.toLong(), Ber.decodeInt(Ber.parse(Ber.int(v))[0].body))
        val o = "1.3.6.1.4.1.14988.1.1.4.2"; assertEquals(o, Ber.decodeOid(Ber.parse(Ber.oid(o))[0].body))
        val big = ByteArray(300) { 7 }; assertEquals(300, Ber.parse(Ber.str(big))[0].body.size)
    }

    // ───── HTTP ─────
    private fun http(handler: (TestExchange) -> Unit) = TestHttpServer(handler)

    @Test fun `http fingerprint reads server header and title without credentials`() {
        val srv = http { ex ->
            ex.responseHeaders.add("Server", "lighttpd/1.4"); val b = "<html><head><TITLE> Wireless Router Setup </TITLE></head></html>".toByteArray()
            ex.sendResponseHeaders(200, b.size.toLong()); ex.responseBody.write(b)
        }
        try {
            val r = HttpProbe().probe(ProbeTarget("127.0.0.1", 2000, httpPort = srv.port))
            assertEquals(Outcome.SUCCESS, r.outcome)
            assertTrue(r.facts.any { it.value == "lighttpd/1.4" }); assertTrue(r.facts.any { it.value == "http-title=Wireless Router Setup" })
        } finally { srv.stop() }
    }

    @Test fun `http 401 is auth rejected with realm and never retries with credentials`() {
        var hits = 0
        val srv = http { ex -> hits++; ex.responseHeaders.add("WWW-Authenticate", "Basic realm=\"NetisAP\""); ex.sendResponseHeaders(401, -1) }
        try {
            val r = HttpProbe().probe(ProbeTarget("127.0.0.1", 2000, httpPort = srv.port))
            assertEquals(Outcome.AUTH_REJECTED, r.outcome); assertTrue(r.facts.any { it.value == "http-realm=NetisAP" }); assertEquals(1, hits)
        } finally { srv.stop() }
    }

    @Test fun `http closed port is not supported and redirects are not followed`() {
        val closed = java.net.ServerSocket(0).use { it.localPort }
        assertEquals(Outcome.NOT_SUPPORTED, HttpProbe().probe(ProbeTarget("127.0.0.1", 1500, httpPort = closed)).outcome)
        val srv = http { ex -> ex.responseHeaders.add("Location", "http://example.invalid/"); ex.sendResponseHeaders(302, -1) }
        try { val r = HttpProbe().probe(ProbeTarget("127.0.0.1", 1500, httpPort = srv.port)); assertTrue(r.facts.any { it.value == "http-status=302" }) } finally { srv.stop() }
    }

    // ───── SSDP ─────
    private val xml = "<root><device><deviceType>urn:schemas-upnp-org:device:InternetGatewayDevice:1</deviceType><friendlyName>Gate &amp; Co</friendlyName><manufacturer>Acme Net</manufacturer><modelName>AP-100</modelName><modelNumber>X1</modelNumber></device></root>"

    @Test fun `ssdp reads description from the target host`() {
        val web = http { ex -> val b = xml.toByteArray(); ex.sendResponseHeaders(200, b.size.toLong()); ex.responseBody.write(b) }
        val (s, _) = udpAgent { "HTTP/1.1 200 OK\r\nLOCATION: http://127.0.0.1:${web.port}/d.xml\r\nSERVER: Linux UPnP/1.0\r\nST: upnp:rootdevice\r\n\r\n".toByteArray() }
        try {
            val r = SsdpProbe().probe(ProbeTarget("127.0.0.1", 2000, ssdpPort = s.localPort))
            assertEquals(Outcome.SUCCESS, r.outcome)
            assertEquals("Acme Net", r.facts.first { it.field == Field.VENDOR }.value)
            assertEquals("AP-100", r.facts.first { it.field == Field.MODEL }.value)
            assertEquals("Gate & Co", r.facts.first { it.field == Field.HOSTNAME }.value)
            assertTrue(r.facts.any { it.value?.contains("InternetGatewayDevice") == true })
        } finally { web.stop() }
    }

    @Test fun `ssdp ignores location that points to another host`() {
        val (s, _) = udpAgent { "HTTP/1.1 200 OK\r\nLOCATION: http://10.255.255.1:80/d.xml\r\nSERVER: x\r\n\r\n".toByteArray() }
        val r = SsdpProbe().probe(ProbeTarget("127.0.0.1", 1500, ssdpPort = s.localPort))
        assertEquals(Outcome.SUCCESS, r.outcome); assertNull(r.facts.firstOrNull { it.field == Field.VENDOR }); assertTrue(r.detail!!.contains("ignored"))
    }

    @Test fun `ssdp silence is timeout and closed port is not supported`() {
        val (s, _) = udpAgent { null }
        assertEquals(Outcome.TIMEOUT, SsdpProbe().probe(ProbeTarget("127.0.0.1", 400, ssdpPort = s.localPort)).outcome)
        assertEquals(Outcome.NOT_SUPPORTED, SsdpProbe().probe(ProbeTarget("127.0.0.1", 1500, ssdpPort = closedUdpPort())).outcome)
    }

    // ───── mDNS ─────
    private fun name(vararg labels: String): ByteArray { val o = ByteArrayOutputStream(); labels.forEach { o.write(it.length); o.write(it.toByteArray()) }; o.write(0); return o.toByteArray() }
    private fun rr(nameBytes: ByteArray, type: Int, rdata: ByteArray): ByteArray {
        val o = ByteArrayOutputStream(); o.write(nameBytes); o.write(type shr 8); o.write(type and 0xff); o.write(0); o.write(1)
        repeat(4) { o.write(0) }; o.write(rdata.size shr 8); o.write(rdata.size and 0xff); o.write(rdata); return o.toByteArray()
    }
    private fun dnsReply(vararg rrs: ByteArray): ByteArray { val o = ByteArrayOutputStream(); listOf(0, 0, 0x84, 0, 0, 0, 0, rrs.size, 0, 0, 0, 0).forEach { o.write(it) }; rrs.forEach { o.write(it) }; return o.toByteArray() }

    @Test fun `dns parser handles compression pointers and bad input`() {
        // PTR _services._dns-sd._udp.local -> _ipp._tcp.local ; الاسم الثاني يستعمل مؤشراً إلى "local" عند الإزاحة 12+...
        val svc = name("_services", "_dns-sd", "_udp", "local")
        val ptrTarget = name("_ipp", "_tcp", "local")
        val msg = dnsReply(rr(svc, 12, ptrTarget))
        val recs = Dns.parse(msg); assertEquals("_ipp._tcp.local", recs[0].data); assertEquals("_services._dns-sd._udp.local", recs[0].name)
        // مؤشر ضغط: الاسم = مؤشر إلى بداية الاسم الأول (الإزاحة 12)
        val ptr = byteArrayOf(0xC0.toByte(), 12)
        val msg2 = dnsReply(rr(svc, 12, ptrTarget), rr(ptr, 1, byteArrayOf(10, 0, 0, 5)))
        val r2 = Dns.parse(msg2); assertEquals("10.0.0.5", r2[1].data); assertEquals("_services._dns-sd._udp.local", r2[1].name)
        try { Dns.parse(byteArrayOf(1, 2, 3)); throw AssertionError("expected failure") } catch (_: IllegalArgumentException) {}
        val loop = ByteArrayOutputStream().also { o -> listOf(0, 0, 0x84, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0xC0, 12, 0, 1, 0, 1, 0, 0, 0, 0, 0, 0).forEach { o.write(it) } }.toByteArray()
        try { Dns.parse(loop); throw AssertionError("expected failure") } catch (_: IllegalArgumentException) {}
    }

    @Test fun `mdns lists announced services over unicast`() {
        val svc = name("_services", "_dns-sd", "_udp", "local")
        val (s, _) = udpAgent { dnsReply(rr(svc, 12, name("_ipp", "_tcp", "local")), rr(svc, 12, name("_printer", "_tcp", "local"))) }
        val r = MdnsProbe().probe(ProbeTarget("127.0.0.1", 600, mdnsPort = s.localPort))
        assertEquals(Outcome.SUCCESS, r.outcome)
        val services = r.facts.first { it.field == Field.SERVICES }.value!!
        assertTrue(services.contains("_ipp._tcp.local") && services.contains("_printer._tcp.local"))
    }

    @Test fun `mdns silence is timeout and closed port is not supported and garbage is error`() {
        val (s, _) = udpAgent { null }
        assertEquals(Outcome.TIMEOUT, MdnsProbe().probe(ProbeTarget("127.0.0.1", 400, mdnsPort = s.localPort)).outcome)
        assertEquals(Outcome.NOT_SUPPORTED, MdnsProbe().probe(ProbeTarget("127.0.0.1", 1500, mdnsPort = closedUdpPort())).outcome)
        val (g, _) = udpAgent { byteArrayOf(9, 9, 9) }
        assertEquals(Outcome.ERROR, MdnsProbe().probe(ProbeTarget("127.0.0.1", 1500, mdnsPort = g.localPort)).outcome)
    }
}
