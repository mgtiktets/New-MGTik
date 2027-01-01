package ps.mgtik.hotspot.domain.servicespackages

enum class FindingLevel { CRITICAL, WARNING, INFO }

enum class FindingCode {
    PLAINTEXT_SERVICE, UNRESTRICTED_SERVICE, MISSING_CERTIFICATE, LOW_STORAGE, LOW_MEMORY,
    PACKAGE_VERSION_MISMATCH, PACKAGE_CHANGE_PENDING, DISABLED_PACKAGES, UPDATE_AVAILABLE
}

/**
 * توصية مبنية على قراءة فعلية. [subject] ما تخصّه (اسم خدمة/حزمة/إصدار)، و[suggested] تغيير مقترح لا يُنفَّذ
 * إلا بطلب المستخدم وبعد عرض أثره.
 */
data class Finding(
    val code: FindingCode,
    val level: FindingLevel,
    val subject: String = "",
    val suggested: ServiceChange? = null
)

object Advisor {
    const val STORAGE_CRITICAL_BYTES = 1L shl 20
    const val STORAGE_LOW_PERCENT = 15
    const val MEMORY_LOW_PERCENT = 10

    fun analyze(inventory: Inventory, update: UpdateInfo? = null): List<Finding> {
        val out = mutableListOf<Finding>()
        val services = inventory.services.orEmpty()
        for (s in services) {
            if (s.disabled || s.kind == ServiceKind.UNKNOWN) continue
            // لا يُقترح تعطيل أو تقييد خدمة التطبيق نفسه
            val own = s.name == inventory.link.serviceName
            if (!s.kind.encrypted) {
                val level = if (s.kind == ServiceKind.TELNET || s.kind == ServiceKind.FTP) FindingLevel.CRITICAL else FindingLevel.WARNING
                out += Finding(FindingCode.PLAINTEXT_SERVICE, level, s.name, if (own) null else ServiceChange(s.name, disabled = true))
            } else if (s.allowedFrom.isEmpty()) {
                out += Finding(FindingCode.UNRESTRICTED_SERVICE, FindingLevel.INFO, s.name)
            }
            if (s.kind.needsCertificate && !s.hasCertificate) out += Finding(FindingCode.MISSING_CERTIFICATE, FindingLevel.WARNING, s.name)
        }

        inventory.system?.let { sys ->
            val free = sys.freeStorageBytes
            val total = sys.totalStorageBytes
            if (free != null && total != null && total > 0) {
                if (free < STORAGE_CRITICAL_BYTES) out += Finding(FindingCode.LOW_STORAGE, FindingLevel.CRITICAL)
                else if (free * 100 / total < STORAGE_LOW_PERCENT) out += Finding(FindingCode.LOW_STORAGE, FindingLevel.WARNING)
            }
            val freeMem = sys.freeMemoryBytes
            val totalMem = sys.totalMemoryBytes
            if (freeMem != null && totalMem != null && totalMem > 0 && freeMem * 100 / totalMem < MEMORY_LOW_PERCENT)
                out += Finding(FindingCode.LOW_MEMORY, FindingLevel.WARNING)
        }

        val packages = inventory.packages.orEmpty()
        val installed = packages.filterNot { it.availableOnly }
        val systemVersion = RosVersion.parse(inventory.system?.version)
        if (systemVersion != null) installed.filterNot { it.disabled }.forEach { p ->
            val v = RosVersion.parse(p.version)
            if (v != null && v != systemVersion) out += Finding(FindingCode.PACKAGE_VERSION_MISMATCH, FindingLevel.CRITICAL, p.name)
        }
        packages.filter { it.scheduled != null }.forEach { out += Finding(FindingCode.PACKAGE_CHANGE_PENDING, FindingLevel.WARNING, it.name) }
        val disabled = installed.filter { it.disabled }
        if (disabled.isNotEmpty()) out += Finding(FindingCode.DISABLED_PACKAGES, FindingLevel.INFO, disabled.joinToString { it.name })

        if (update?.updateAvailable == true) out += Finding(FindingCode.UPDATE_AVAILABLE, FindingLevel.INFO, update.latest.orEmpty())
        return out.sortedBy { it.level.ordinal }
    }
}
