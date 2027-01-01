package ps.mgtik.hotspot.domain.governance.config

enum class Severity { HIGH, MEDIUM, LOW }
enum class Certainty { CONFIRMED, REVIEW }

data class Finding(
    val rule: String,
    val severity: Severity,
    val certainty: Certainty,
    val section: SectionId,
    val key: String,
    val title: String,
    /** القيم التي بُني عليها الحكم. */
    val evidence: String
)

data class Inspection(val findings: List<Finding>, /** قواعد لم تُقيَّم لنقص قسم. */ val skipped: List<String>)

/** قواعد أمنية وقواعد اتساق على لقطة واحدة. خلو النتائج لا يعني أن الشبكة سليمة. */
object ConfigInspector {
    fun inspect(snapshot: ConfigSnapshot): Inspection {
        val findings = mutableListOf<Finding>()
        val skipped = mutableListOf<String>()

        fun rule(id: String, vararg needs: SectionId, body: () -> Unit) {
            if (needs.all { snapshot.sections[it]?.status == SectionStatus.CAPTURED }) body() else skipped += id
        }
        fun items(id: SectionId) = snapshot.sections[id]?.items.orEmpty()
        fun enabled(id: SectionId) = items(id).filter { it.fields["disabled"] != "true" }

        rule("SEC_PLAIN_SERVICE", SectionId.SERVICES) {
            enabled(SectionId.SERVICES).filter { it.key in setOf("telnet", "ftp", "www", "api") }.forEach {
                findings += Finding("SEC_PLAIN_SERVICE", if (it.key == "telnet" || it.key == "ftp") Severity.HIGH else Severity.MEDIUM,
                    Certainty.CONFIRMED, SectionId.SERVICES, it.key, "خدمة إدارة غير مشفّرة مفعّلة", "name=${it.key} disabled=false")
            }
        }
        rule("SEC_OPEN_SERVICE", SectionId.SERVICES) {
            enabled(SectionId.SERVICES).filter { it.fields["address"].isNullOrEmpty() }.forEach {
                findings += Finding("SEC_OPEN_SERVICE", Severity.MEDIUM, Certainty.REVIEW, SectionId.SERVICES, it.key,
                    "خدمة دون تقييد عنوان (قد تحميها قواعد Firewall)", "address=")
            }
        }
        rule("SEC_REMOTE_DNS", SectionId.DNS) {
            items(SectionId.DNS).filter { it.fields["allow-remote-requests"] == "true" }.forEach {
                findings += Finding("SEC_REMOTE_DNS", Severity.MEDIUM, Certainty.REVIEW, SectionId.DNS, it.key,
                    "DNS يقبل طلبات خارجية؛ تأكد من منعها من جهة الإنترنت", "allow-remote-requests=true")
            }
        }

        val interfaces = items(SectionId.INTERFACES).associateBy { it.fields["name"].orEmpty() }
        fun checkInterface(ruleId: String, section: SectionId) = rule(ruleId, section, SectionId.INTERFACES) {
            enabled(section).forEach { item ->
                val name = item.fields["interface"]?.takeIf { it.isNotEmpty() } ?: return@forEach
                val target = interfaces[name]
                if (target == null) {
                    // منفذ الجسر قد يشير إلى قائمة واجهات
                    val certainty = if (section == SectionId.BRIDGE_PORT) Certainty.REVIEW else Certainty.CONFIRMED
                    findings += Finding(ruleId, Severity.HIGH, certainty, section, item.key, "يشير إلى واجهة غير موجودة", "interface=$name")
                } else if (target.fields["disabled"] == "true") {
                    findings += Finding(ruleId, Severity.LOW, Certainty.REVIEW, section, item.key, "مفعّل على واجهة معطّلة", "interface=$name disabled=true")
                }
            }
        }
        checkInterface("CFG_ADDRESS_INTERFACE", SectionId.IP_ADDRESS)
        checkInterface("CFG_DHCP_INTERFACE", SectionId.DHCP_SERVER)
        checkInterface("CFG_HOTSPOT_INTERFACE", SectionId.HOTSPOT)
        checkInterface("CFG_BRIDGE_PORT", SectionId.BRIDGE_PORT)

        rule("CFG_HOTSPOT_PROFILE", SectionId.HOTSPOT, SectionId.HOTSPOT_PROFILE) {
            val profiles = items(SectionId.HOTSPOT_PROFILE).map { it.fields["name"] }.toSet()
            enabled(SectionId.HOTSPOT).forEach {
                val profile = it.fields["profile"] ?: return@forEach
                if (profile !in profiles) findings += Finding("CFG_HOTSPOT_PROFILE", Severity.HIGH, Certainty.CONFIRMED,
                    SectionId.HOTSPOT, it.key, "ملف الهوتسبوت غير موجود", "profile=$profile")
            }
        }
        return Inspection(findings.sortedBy { it.severity }, skipped)
    }
}
