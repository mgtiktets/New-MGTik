package ps.mgtik.hotspot.domain.network

import ps.mgtik.hotspot.domain.network.NetworkServices as NS

/** سعة نطاق DHCP من /ip/pool و/ip/pool/used. [used] = null إن تعذرت قراءة المستعمل (لا يُعرض صفر مختلق). */
data class PoolUse(val pool: String, val total: Long, val used: Long?) {
    val nearlyFull get() = used != null && total > 0 && used * 10 >= total * 9
}

data class RadiusCounters(val server: String, val requests: Long, val rejects: Long, val timeouts: Long)

/** عينة صحة حية. null = لم يُفحص أو تعذر الفحص. */
data class HealthSample(
    val dnsResolves: Boolean? = null,
    val radius: List<RadiusCounters> = emptyList(),
    /** فحص ICMP إلى عنوان IP ثابت؛ لا يُستخدم للاستدلال على نجاح DNS. */
    val icmpReachable: Boolean? = null,
    /** false عندما تعذر جمع عدادات RADIUS؛ لا تستبدل خط الأساس بعينة ناقصة. */
    val radiusAvailable: Boolean = true
)

object ServiceAlerts {
    /** مفتاح غير حساس للأسرار يميز نقطة الاتصال والجهاز الفعلي إن توفر معرّفه. */
    fun targetIdentity(host: String, apiPort: Int, routerId: String): String =
        "$host:$apiPort|$routerId"

    /** عند تعذر فحص RADIUS نحتفظ بآخر baseline موثوق بدلاً من استبداله بعينة فارغة. */
    fun radiusBaseline(previous: HealthSample?, current: HealthSample): List<RadiusCounters> =
        if (current.radiusAvailable) current.radius else previous?.radius.orEmpty()

    /**
     * Stable identity for notification de-duplication.
     * Dynamic counter/capacity values are excluded only for known alert formats;
     * identifiers (service/server/pool names and IP addresses) remain intact.
     */
    fun shouldPublish(alerts: List<String>, sameTarget: Boolean, previousSignature: String?): Boolean {
        if (alerts.isEmpty()) return false
        val signature = notificationSignature(alerts)
        return !sameTarget || signature != previousSignature.orEmpty()
    }

    fun notificationSignature(alerts: List<String>): String = alerts.map { alert ->
        when {
            alert.startsWith("RADIUS ") && alert.contains(": طلبات بلا رد") ->
                alert.substringBefore(": طلبات بلا رد") + ": طلبات بلا رد"
            alert.startsWith("RADIUS ") && alert.contains(": طلبات مرفوضة") ->
                alert.substringBefore(": طلبات مرفوضة") + ": طلبات مرفوضة"
            alert.startsWith("نطاق ") && alert.contains(" قارب على النفاد") ->
                alert.substringBefore(" قارب على النفاد") + " قارب على النفاد"
            else -> alert
        }
    }.distinct().sorted().joinToString("\n")

    fun capacity(tables: Map<String, List<Row>>): List<PoolUse> {
        val pools = tables[NS.POOL].orEmpty().associateBy { it.text("name") }
        val used = tables[NetworkPlans.POOL_USED]
        return tables[NS.DHCP].orEmpty().filter { !it.flag("disabled") }.map { it.text("address-pool") }.distinct().mapNotNull { name ->
            val pool = pools[name] ?: return@mapNotNull null
            val total = NS.parseRanges(pool.text("ranges")).sumOf { it.last - it.first + 1 }
            PoolUse(name, total, used?.filter { it.text("pool") == name }?.map { it.text("address") }?.distinct()?.size?.toLong())
        }
    }

    /** [previous] لمقارنة العدادات وحالات الخدمات بالعينة السابقة. عدادات أقل من السابقة = إعادة إقلاع فتُتجاهل. */
    fun evaluate(
        report: NS.Report, pools: List<PoolUse>, health: HealthSample,
        previousHealth: HealthSample? = null, previousStates: Map<String, String> = emptyMap()
    ): List<String> = buildList {
        report.issues.filter { it.severity == NS.Severity.ERROR }.forEach { add("${it.service}: ${it.message}") }
        report.statuses.values.forEach {
            if (previousStates[it.service.name] == NS.State.ENABLED.name && it.state == NS.State.STOPPED) add("${it.service}: توقفت الخدمة")
        }
        pools.filter { it.nearlyFull }.forEach { add("نطاق ${it.pool} قارب على النفاد (${it.used}/${it.total})") }
        if (health.dnsResolves == false) add("DNS: فشل تحليل الاسم")
        if (health.icmpReachable == false) add("الوصول الشبكي: لا يوجد رد ICMP من 1.1.1.1؛ قد يكون ICMP محجوباً")
        health.radius.forEach { now ->
            val old = previousHealth?.radius?.firstOrNull { it.server == now.server } ?: return@forEach
            if (now.timeouts > old.timeouts) add("RADIUS ${now.server}: طلبات بلا رد (${now.timeouts - old.timeouts})")
            if (now.rejects > old.rejects) add("RADIUS ${now.server}: طلبات مرفوضة (${now.rejects - old.rejects})")
        }
    }.distinct()
}
