package ps.mgtik.hotspot.domain.servicespackages

/** تحويل صفوف RouterOS إلى نماذج. مفتاح غائب = قيمة null، لا قيمة مفترضة. */
object InventoryParser {

    private fun Row.text(key: String): String? = this[key]?.trim()?.takeIf { it.isNotEmpty() }
    private fun Row.flag(key: String): Boolean = this[key].let { it == "true" || it == "yes" }

    /**
     * صفوف /ip/service. الإصدارات الحديثة من RouterOS 7 تضيف صفوفاً ديناميكية (منافذ تفتحها ميزات أخرى، واتصالات
     * مفتوحة) بنفس الأسماء أحياناً؛ ليست خدمات قابلة للتعديل فتُستبعد.
     */
    fun services(rows: List<Row>): List<RouterService> = rows
        .filterNot { it.flag("dynamic") || it.flag("connection") }
        .mapNotNull { r ->
            val name = r.text("name") ?: return@mapNotNull null
            val key = listOf("available-from", "address").firstOrNull { r.containsKey(it) }
            RouterService(
                ref = r.text(".id") ?: name,
                name = name,
                port = r.text("port")?.toIntOrNull(),
                disabled = r.flag("disabled"),
                invalid = r.flag("invalid"),
                allowedFrom = key?.let { splitList(r[it]) } ?: emptyList(),
                allowedFromKey = key,
                certificate = r.text("certificate"),
                tlsVersion = r.text("tls-version"),
                vrf = r.text("vrf")
            )
        }

    fun splitList(value: String?): List<String> =
        value.orEmpty().split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }

    fun system(resource: Row, routerboard: Row?): SystemProfile = SystemProfile(
        version = resource.text("version"),
        architecture = resource.text("architecture-name"),
        boardName = resource.text("board-name"),
        model = routerboard?.text("model"),
        freeStorageBytes = resource.text("free-hdd-space")?.toLongOrNull(),
        totalStorageBytes = resource.text("total-hdd-space")?.toLongOrNull(),
        freeMemoryBytes = resource.text("free-memory")?.toLongOrNull(),
        totalMemoryBytes = resource.text("total-memory")?.toLongOrNull(),
        cpuLoadPercent = resource.text("cpu-load")?.toIntOrNull(),
        uptime = resource.text("uptime")
    )

    fun packages(rows: List<Row>): List<RouterPackage> = rows.mapNotNull { r ->
        RouterPackage(
            name = r.text("name") ?: return@mapNotNull null,
            version = r.text("version"),
            disabled = r.flag("disabled"),
            availableOnly = r.flag("available"),
            scheduled = r.text("scheduled"),
            buildTime = r.text("build-time")
        )
    }.sortedBy { it.name }

    fun update(row: Row): UpdateInfo =
        UpdateInfo(row.text("channel"), row.text("installed-version"), row.text("latest-version"), row.text("status"))
}
