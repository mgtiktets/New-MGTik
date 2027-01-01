package ps.mgtik.hotspot.domain.routerhealth

import ps.mgtik.hotspot.domain.usecase.LiveSessionRules

/** صف RouterOS كخريطة نصية (كما يعيدها RouterApi في REST وAPI الثنائي). المحلِّلات نقية وبلا شبكة. */
typealias Row = Map<String, String>

object RouterHealthParser {

    private fun Row.s(k: String) = this[k]?.trim()?.takeIf { it.isNotEmpty() }
    private fun Row.l(k: String) = s(k)?.toLongOrNull()
    private fun Row.on(k: String) = s(k) == "true" || s(k) == "yes"

    fun system(r: Row): SystemInfo = SystemInfo(
        version = r.s("version"), architecture = r.s("architecture-name"), boardName = r.s("board-name"), platform = r.s("platform"),
        uptime = r.s("uptime"), uptimeSeconds = LiveSessionRules.parseUptimeSeconds(r.s("uptime")), buildTime = r.s("build-time")
    )

    fun resources(r: Row): ResourceInfo {
        fun cap(total: String, free: String): Capacity? {
            val t = r.l(total) ?: return null; val f = r.l(free) ?: return null
            return if (t > 0 && f in 0..t) Capacity(t, f) else null   // قيم غير منطقية لا تُعرض
        }
        return ResourceInfo(
            cpuLoadPercent = r.s("cpu-load")?.toIntOrNull()?.takeIf { it in 0..100 }, cpuCount = r.s("cpu-count")?.toIntOrNull(),
            memory = cap("total-memory", "free-memory"), storage = cap("total-hdd-space", "free-hdd-space"),
            badBlocksPercent = r.s("bad-blocks")?.toIntOrNull()
        )
    }

    /** رقم مع وحدة اختيارية مفهومة فقط (V, C, °C, mV)؛ أي نص آخر (مثل 0xFF) ليس قراءة. */
    private val NUM = Regex("^(-?\\d+(?:\\.\\d+)?)\\s*(?:°?[CcVv]|mV)?$")
    private fun number(raw: String?): Double? = raw?.trim()?.let { NUM.find(it)?.groupValues?.get(1)?.toDoubleOrNull() }

    /**
     * /system/health: RouterOS 6 يعيد صفاً واحداً بمفاتيح مسطحة (voltage, temperature, cpu-temperature)، وRouterOS 7 صفوف name/value.
     * الصف الفارغ أو غياب المفتاح ⇒ الجهاز لا يملك المستشعر (UNSUPPORTED_BY_DEVICE) لا «صفر». قيمة خارج المعقول ⇒ FAILED ولا تُعرض.
     */
    fun health(rows: List<Row>): Pair<Reading<Double>, Reading<Double>> {
        val flat = HashMap<String, String>()
        rows.forEach { r ->
            val name = r["name"]
            if (name != null && r["value"] != null) flat[name.trim()] = r["value"]!!    // صيغة v7
            else r.forEach { (k, v) -> flat[k] = v }                                    // صيغة v6
        }
        fun reading(vararg keys: String, range: ClosedFloatingPointRange<Double>, label: String): Reading<Double> {
            val raw = keys.firstNotNullOfOrNull { flat[it] } ?: return Reading.unsupported()
            val v = number(raw) ?: return Reading.failed("$label: $raw")
            return if (v in range) Reading.ok(v) else Reading.failed("$label: $raw")
        }
        val temp = reading("temperature", "cpu-temperature", range = -40.0..150.0, label = "temperature")
        val volt = reading("voltage", range = 1.0..100.0, label = "voltage")
        return temp to volt
    }

    fun interfaces(rows: List<Row>): InterfaceSummary {
        val disabled = rows.count { it.on("disabled") }
        val running = rows.count { it.on("running") && !it.on("disabled") }
        val down = rows.filter { !it.on("disabled") && !it.on("running") }.mapNotNull { it.s("name") }
        return InterfaceSummary(rows.size, running, disabled, down)
    }

    fun hardware(r: Row?): Reading<HardwareInfo> {
        if (r == null || r.isEmpty()) return Reading.unsupported()    // مثل CHR: لا routerboard
        return Reading.ok(HardwareInfo(r.s("model"), r.s("serial-number"), r.s("upgrade-firmware") ?: r.s("firmware"), r.s("current-firmware")))
    }

    /** خدمات بجداول عناصر (bridge/dhcp-server/hotspot/radius): المفعّل = غير معطّل وغير invalid. */
    fun tableService(rows: List<Row>): ServiceState {
        val active = rows.count { !it.on("disabled") && !it.on("invalid") }
        return ServiceState(rows.size, active)
    }

    /** DNS إعداد مفرد: يُعتبر «مضبوطاً» إن وُجد خادم يدوي أو ديناميكي؛ allow-remote-requests تفصيل فقط. */
    fun dns(r: Row?): ServiceState {
        if (r == null) return ServiceState(0, 0)
        val servers = (r.s("servers").orEmpty().split(",") + r.s("dynamic-servers").orEmpty().split(",")).map { it.trim() }.filter { it.isNotEmpty() }
        val remote = if (r.on("allow-remote-requests")) "allow-remote-requests" else null
        return ServiceState(1, if (servers.isNotEmpty()) 1 else 0, listOfNotNull("${servers.size} servers", remote).joinToString(" · "))
    }
}

/** مستويات عرض المؤشرات (تلوين فقط؛ ليست حكماً على الجهاز). */
enum class Level { OK, WARN, CRIT, NEUTRAL }

object RouterHealthRules {
    fun cpu(p: Int?): Level = when { p == null -> Level.NEUTRAL; p >= 95 -> Level.CRIT; p >= 80 -> Level.WARN; else -> Level.OK }
    fun memory(usedPercent: Int?): Level = when { usedPercent == null -> Level.NEUTRAL; usedPercent >= 95 -> Level.CRIT; usedPercent >= 85 -> Level.WARN; else -> Level.OK }
    fun storage(usedPercent: Int?): Level = when { usedPercent == null -> Level.NEUTRAL; usedPercent >= 90 -> Level.CRIT; usedPercent >= 80 -> Level.WARN; else -> Level.OK }
    fun temperature(c: Double?): Level = when { c == null -> Level.NEUTRAL; c >= 80 -> Level.CRIT; c >= 70 -> Level.WARN; else -> Level.OK }
    fun interfaces(s: InterfaceSummary?): Level = when { s == null -> Level.NEUTRAL; s.downEnabled > 0 -> Level.WARN; else -> Level.OK }

    /** وقت آخر إعادة تشغيل تقريبي = وقت القراءة − مدة التشغيل؛ null إن لم تُقرأ المدة. */
    fun bootTimeMs(readAtMs: Long, uptimeSeconds: Long?): Long? = uptimeSeconds?.let { readAtMs - it * 1000 }
}
