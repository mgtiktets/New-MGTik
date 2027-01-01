package ps.mgtik.hotspot.domain.servicespackages

/** مكان أرشيف الحزم الإضافية الرسمي لإصدار ومعمارية بعينهما. */
data class CatalogRequest(val version: String, val arch: String) {
    val zipName: String get() = "all_packages-$arch-$version.zip"
    val zipUrl: String get() = "${PackageCatalog.BASE}/$version/$zipName"
    val checksumUrl: String get() = "$zipUrl.sha256"
}

data class CatalogPackage(val name: String, val fileName: String, val sizeBytes: Long)

/** سبب رفض حزمة قبل أي نقل. */
enum class InstallBlock { ALREADY_INSTALLED, NOT_ENOUGH_SPACE, SPACE_UNKNOWN, NOTHING_SELECTED }

object PackageCatalog {
    const val BASE = "https://download.mikrotik.com/routeros"
    /** هامش يُترك حراً فوق حجم الملفات. */
    const val SPACE_MARGIN_BYTES = 512L * 1024

    private val ARCHES = setOf("arm", "arm64", "mipsbe", "mmips", "smips", "ppc", "tile", "x86")

    /** قيمة architecture-name ← اسم المعمارية في ملفات MikroTik؛ null = غير معروفة فلا تُعرض أي حزمة. */
    fun archOf(architectureName: String?): String? = architectureName?.trim()?.lowercase()
        ?.let { if (it == "x86_64") "x86" else it }
        ?.takeIf { it in ARCHES }

    /** الحزم الإضافية يجب أن تطابق إصدار النظام المثبت تماماً، فلا يُطلب غيره. */
    fun request(system: SystemProfile?): CatalogRequest? {
        val arch = archOf(system?.architecture) ?: return null
        val version = system?.version?.trim()?.substringBefore(' ')?.takeIf { RosVersion.parse(it) != null } ?: return null
        return CatalogRequest(version, arch)
    }

    /**
     * اسم ملف داخل الأرشيف ← اسم الحزمة، فقط إن طابق الإصدار والمعمارية: "name-version-arch.npk"،
     * وفي x86 على RouterOS 7 بلا لاحقة معمارية.
     */
    fun packageName(fileName: String, request: CatalogRequest): String? {
        val suffixes = buildList {
            add("-${request.version}-${request.arch}.npk")
            if (request.arch == "x86") add("-${request.version}.npk")
        }
        val suffix = suffixes.firstOrNull { fileName.endsWith(it) } ?: return null
        return fileName.dropLast(suffix.length).takeIf { it.matches(Regex("[a-z0-9][a-z0-9-]*")) && !it.any { c -> c == '/' } }
            ?.takeUnless { RosVersion.parse(it.substringAfterLast('-')) != null }
    }

    /** لا يُعرض ما هو مثبت أصلاً. */
    fun notInstalled(catalog: List<CatalogPackage>, installed: List<RouterPackage>): List<CatalogPackage> {
        val names = installed.filterNot { it.availableOnly }.map { it.name }.toSet()
        return catalog.filter { it.name !in names }.sortedBy { it.name }
    }

    fun check(selected: List<CatalogPackage>, installed: List<RouterPackage>, freeBytes: Long?): InstallBlock? = when {
        selected.isEmpty() -> InstallBlock.NOTHING_SELECTED
        notInstalled(selected, installed).size != selected.size -> InstallBlock.ALREADY_INSTALLED
        freeBytes == null -> InstallBlock.SPACE_UNKNOWN
        selected.sumOf { it.sizeBytes } + SPACE_MARGIN_BYTES > freeBytes -> InstallBlock.NOT_ENOUGH_SPACE
        else -> null
    }
}
