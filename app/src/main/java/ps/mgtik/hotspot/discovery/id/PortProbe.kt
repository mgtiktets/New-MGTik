package ps.mgtik.hotspot.discovery.id

import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException

/**
 * فحص اتصال TCP فقط (بلا إرسال أي بيانات) لمنافذ الإدارة المعروفة (افتراضياً 80/443/8080/8291) كي نعرف **وسائل الوصول المتاحة فعلاً**
 * لا المفترَضة. أربعة منافذ كحدّ أدنى لجهاز واحد؛ ليس مسحاً للمنافذ. مغلق/مرفوض = ConnectException، مهلة = مرشَّح (filtered).
 * الناتج: حقائق `tcp-open=PORT` للمفتوح فقط، و`tcp-filtered=PORT` للمهلة.
 */
class PortProbe : IdentificationProbe {
    override val protocol = "PORTS"

    override fun probe(target: ProbeTarget): ProbeResult = guarded(protocol, EvSource.HTTP) {
        val open = ArrayList<Int>(); val filtered = ArrayList<Int>(); var refused = 0
        for (p in target.managementPorts.distinct().take(8)) {
            try { Socket().use { s -> s.connect(InetSocketAddress(target.ip, p), target.portTimeoutMs); open += p } }
            catch (e: ConnectException) { refused++ }
            catch (e: SocketTimeoutException) { filtered += p }
        }
        val facts = open.map { Fact(Field.SERVICES, "tcp-open=$it", FactStatus.DIRECT, EvSource.HTTP) } + filtered.map { Fact(Field.SERVICES, "tcp-filtered=$it", FactStatus.DIRECT, EvSource.HTTP) }
        when {
            open.isNotEmpty() -> ProbeResult(protocol, EvSource.HTTP, Outcome.SUCCESS, facts, detail = "open=${open.joinToString(",")}")
            filtered.size == target.managementPorts.distinct().take(8).size -> ProbeResult(protocol, EvSource.HTTP, Outcome.TIMEOUT, facts, detail = "all ports silent (filtered or host down)")
            else -> ProbeResult(protocol, EvSource.HTTP, Outcome.NOT_SUPPORTED, facts, detail = "no management port open")
        }
    }

    /** هل الجهاز مفتوح على أحد المنافذ؟ (للتأكيد النشط عند الاشتباه بالانقطاع). true=استجاب، false=لم يستجب. */
    fun reachable(ip: String, ports: List<Int>, timeoutMs: Int = 1_500): Boolean {
        for (p in ports.distinct().take(4)) {
            try { Socket().use { it.connect(InetSocketAddress(ip, p), timeoutMs) }; return true }
            catch (e: ConnectException) { return true } // الرفض يعني أن المضيف حيّ ويردّ (RST) رغم غلق المنفذ
            catch (e: SocketTimeoutException) { /* جرّب التالي */ }
            catch (e: java.io.IOException) { /* لا مسار */ }
        }
        return false
    }
}
