package ps.mgtik.hotspot.discovery.settings

import ps.mgtik.hotspot.discovery.id.HttpProbe
import ps.mgtik.hotspot.discovery.id.IdentificationProbe
import ps.mgtik.hotspot.discovery.id.MdnsProbe
import ps.mgtik.hotspot.discovery.id.PortProbe
import ps.mgtik.hotspot.discovery.id.SnmpProbe
import ps.mgtik.hotspot.discovery.id.SnmpV3Probe
import ps.mgtik.hotspot.discovery.id.SsdpProbe
import ps.mgtik.hotspot.discovery.monitor.MonitorPolicy

/**
 * إعدادات الاكتشاف والمراقبة (حقيقية: تقرؤها المراقبة والتعرف). كل قيمة تُقيَّد بحدود آمنة ([clamped]) فلا يستطيع ضبط خاطئ
 * إغراق الراوتر (فاصل أدنى 30 ث) ولا تعطيل الحماية من الإنذارات الكاذبة (غيابان على الأقل، مهلة دقيقة على الأقل).
 * لا تُخزَّن هنا بيانات اعتماد (SNMP community تُدخَل لحظياً في المختبر فقط).
 */
data class DiscoverySettings(
    val monitorIntervalSec: Int = 60,
    val missesToOffline: Int = 3,
    val graceMinutes: Int = 3,
    val alertCooldownMin: Int = 15,
    val snmp: Boolean = true,
    val ssdp: Boolean = true,
    val mdns: Boolean = true,
    val http: Boolean = true,
    val ports: Boolean = true,
    val timeoutSec: Int = 3,
    val externalLookup: Boolean = false,
    val retentionDays: Int = 90,
    /** أنواع التنبيهات الاختيارية (انقطاع/عودة/عدم استقرار الأجهزة المسجَّلة مفعّلة دائماً). */
    val alertNewDevice: Boolean = true,
    val alertUnknownDevice: Boolean = false,
    val alertIdentityChange: Boolean = true,
    val alertConflict: Boolean = true,
    /** تكرار الاكتشاف الدوري بالدقائق (0 = يدوي فقط). */
    val discoveryEveryMin: Int = 60,
    /** أجهزة مستثناة (MAC) من الاقتراحات والتنبيهات؛ تبقى ظاهرة في القوائم. */
    val excludedMacs: Set<String> = emptySet()
) {
    fun clamped() = copy(
        monitorIntervalSec = monitorIntervalSec.coerceIn(30, 600), missesToOffline = missesToOffline.coerceIn(2, 10), graceMinutes = graceMinutes.coerceIn(1, 30),
        alertCooldownMin = alertCooldownMin.coerceIn(1, 240), timeoutSec = timeoutSec.coerceIn(1, 10), retentionDays = retentionDays.coerceIn(30, 365),
        discoveryEveryMin = if (discoveryEveryMin <= 0) 0 else discoveryEveryMin.coerceIn(15, 1440),
        excludedMacs = excludedMacs.mapNotNull { ps.mgtik.hotspot.discovery.core.Mac.normalize(it) }.toSet()
    )

    /** سياسة المراقبة العادية. الجهاز «المهم» يأخذ الأسرع بين إعداداتك وحد أقصى (غيابان/دقيقتان) دون تجاوز الحد الأدنى الآمن. */
    fun monitorPolicy(critical: Boolean = false): MonitorPolicy {
        val s = clamped()
        val base = MonitorPolicy(missesToOffline = s.missesToOffline, graceMs = s.graceMinutes * 60_000L, alertCooldownMs = s.alertCooldownMin * 60_000L)
        return if (critical) base.copy(missesToOffline = minOf(base.missesToOffline, 2), graceMs = minOf(base.graceMs, 2 * 60_000L)) else base
    }

    /** وحدات التعرف المفعّلة فقط (تعطيل وحدة لا يمسّ غيرها). */
    fun enabledProbes(): List<IdentificationProbe> = buildList {
        if (snmp) { add(SnmpV3Probe()); add(SnmpProbe()) }; if (ssdp) add(SsdpProbe()); if (mdns) add(MdnsProbe()); if (http) add(HttpProbe()); if (ports) add(PortProbe())
    }

    fun toMap(): Map<String, String> = mapOf(
        "interval" to monitorIntervalSec.toString(), "misses" to missesToOffline.toString(), "grace" to graceMinutes.toString(), "cooldown" to alertCooldownMin.toString(),
        "snmp" to snmp.toString(), "ssdp" to ssdp.toString(), "mdns" to mdns.toString(), "http" to http.toString(), "ports" to ports.toString(),
        "timeout" to timeoutSec.toString(), "external" to externalLookup.toString(), "retention" to retentionDays.toString(),
        "aNew" to alertNewDevice.toString(), "aUnknown" to alertUnknownDevice.toString(), "aIdentity" to alertIdentityChange.toString(), "aConflict" to alertConflict.toString(),
        "discEvery" to discoveryEveryMin.toString(), "excluded" to excludedMacs.sorted().joinToString(",")
    )

    fun isExcluded(mac: String?): Boolean = ps.mgtik.hotspot.discovery.core.Mac.normalize(mac)?.let { it in excludedMacs } == true

    companion object {
        /** يقرأ من أي مخزن مفاتيح/قيم؛ القيم التالفة تعود للافتراضي ثم تُقيَّد. */
        fun from(get: (String) -> String?): DiscoverySettings {
            val d = DiscoverySettings()
            fun i(k: String, def: Int) = get(k)?.toIntOrNull() ?: def
            fun b(k: String, def: Boolean) = get(k)?.toBooleanStrictOrNull() ?: def
            return DiscoverySettings(
                i("interval", d.monitorIntervalSec), i("misses", d.missesToOffline), i("grace", d.graceMinutes), i("cooldown", d.alertCooldownMin),
                b("snmp", d.snmp), b("ssdp", d.ssdp), b("mdns", d.mdns), b("http", d.http), b("ports", d.ports), i("timeout", d.timeoutSec), b("external", d.externalLookup), i("retention", d.retentionDays),
                b("aNew", d.alertNewDevice), b("aUnknown", d.alertUnknownDevice), b("aIdentity", d.alertIdentityChange), b("aConflict", d.alertConflict),
                i("discEvery", d.discoveryEveryMin), get("excluded")?.split(",")?.filter { it.isNotBlank() }?.toSet().orEmpty()
            ).clamped()
        }
    }
}
