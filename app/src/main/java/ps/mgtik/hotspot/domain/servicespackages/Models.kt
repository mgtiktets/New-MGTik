package ps.mgtik.hotspot.domain.servicespackages

/** صف RouterOS كما قُرئ: كل القيم نصوص. */
typealias Row = Map<String, String>

enum class RiskLevel { LOW, MEDIUM, HIGH, UNKNOWN }

/** الخدمات المعروفة لوصفها فقط؛ أي خدمة أخرى يعيدها الراوتر تُعرض أيضاً بنوع [UNKNOWN]. */
enum class ServiceKind(val routerName: String, val encrypted: Boolean, val needsCertificate: Boolean = false) {
    SSH("ssh", true),
    TELNET("telnet", false),
    WINBOX("winbox", true),
    API("api", false),
    API_SSL("api-ssl", true, true),
    WWW("www", false),
    WWW_SSL("www-ssl", true, true),
    FTP("ftp", false),
    REVERSE_PROXY("reverse-proxy", true),
    UNKNOWN("", false);

    companion object {
        fun of(name: String): ServiceKind = entries.firstOrNull { it != UNKNOWN && it.routerName == name } ?: UNKNOWN
    }
}

data class RouterService(
    /** `.id` إن أعاده الراوتر، وإلا الاسم. */
    val ref: String,
    val name: String,
    val port: Int?,
    val disabled: Boolean,
    val invalid: Boolean,
    /** العناوين المسموح لها بالوصول؛ فارغة = لا تقييد. */
    val allowedFrom: List<String>,
    /** اسم خاصية التقييد كما ظهرت في صف الراوتر (address أو available-from)؛ null = لم تظهر في الصف. */
    val allowedFromKey: String?,
    val certificate: String?,
    val tlsVersion: String?,
    val vrf: String?
) {
    val kind: ServiceKind get() = ServiceKind.of(name)
    val enabled: Boolean get() = !disabled
    val hasCertificate: Boolean get() = !certificate.isNullOrBlank() && certificate != "none"
}

data class SystemProfile(
    val version: String?,
    val architecture: String?,
    val boardName: String?,
    val model: String?,
    val freeStorageBytes: Long?,
    val totalStorageBytes: Long?,
    val freeMemoryBytes: Long?,
    val totalMemoryBytes: Long?,
    val cpuLoadPercent: Int?,
    val uptime: String?
)

data class RouterPackage(
    val name: String,
    val version: String?,
    val disabled: Boolean,
    /** يعرضه الراوتر ضمن القائمة لكنه غير مثبّت (RouterOS 7 الحديث). */
    val availableOnly: Boolean,
    /** تغيير مجدول ينتظر إعادة التشغيل (مثل "scheduled for disable"). */
    val scheduled: String?,
    val buildTime: String?
)

data class UpdateInfo(val channel: String?, val installed: String?, val latest: String?, val status: String?) {
    /** null = لم يثبت شيء (لا إصدار أحدث معروف من الراوتر). */
    val updateAvailable: Boolean?
        get() {
            val l = RosVersion.parse(latest) ?: return null
            val i = RosVersion.parse(installed) ?: return null
            return l > i
        }
}

/** اتصال التطبيق الحالي: الخدمة التي يمرّ عبرها، فلا يُسمح بقطعها من التطبيق نفسه. */
data class ActiveLink(val serviceName: String, val port: Int)

enum class Section { SYSTEM, ROUTERBOARD, SERVICES, PACKAGES }

/** لقطة قراءة واحدة. القسم الذي فشلت قراءته يبقى null ويُذكر سببه في [errors]: لا قيم افتراضية. */
data class Inventory(
    val readAtMs: Long,
    val link: ActiveLink,
    val system: SystemProfile?,
    val services: List<RouterService>?,
    val packages: List<RouterPackage>?,
    val errors: Map<Section, String> = emptyMap()
) {
    /** حالة الحزم التي تعتمد عليها مراكز التطبيق؛ null لا يتحول إلى «مفقود». */
    val featureReadiness: List<RouterFeatureDependencies.Readiness>
        get() = RouterFeatureDependencies.evaluateAll(packages, system?.version)
}
