package ps.mgtik.hotspot.domain.governance.config

import ps.mgtik.hotspot.ops.core.SecretKeys

/** بصمة ثابتة للقيمة السرية (HMAC في التطبيق) تكشف التغير دون حفظ القيمة. */
fun interface SecretFingerprinter {
    fun fingerprint(value: String): String
}

class ConfigNormalizer(private val fingerprinter: SecretFingerprinter) {

    fun normalize(section: SectionId, rows: List<Map<String, String>>): List<ConfigItem> {
        val items = rows.filterNot { it["dynamic"] == "true" || it["dynamic"] == "yes" }.map { row ->
            val original = row.filterKeys { k -> !isIgnored(section, k) }
                .mapValues { (k, v) -> if (isSecret(k) && v.isNotEmpty()) SECRET_PREFIX + fingerprinter.fingerprint(v) else v }
            val fields = original.mapValues { (_, v) -> canonical(v) }.toSortedMap()
            ConfigItem(keyOf(section, fields), fields, original)
        }
        if (section.kind != SectionKind.KEYED) return items
        // مفاتيح مكررة: لا يمكن تحديد هوية العنصر بثبات
        val duplicated = items.groupingBy { it.key }.eachCount().filterValues { it > 1 }.keys
        return items.map { if (it.key in duplicated || it.key.isBlank()) it.copy(ambiguous = true) else it }
            .sortedWith(compareBy<ConfigItem> { it.key }.thenBy { it.fields.toString() })
    }

    private fun isIgnored(section: SectionId, key: String) =
        key.startsWith(".") || key.startsWith("fp-") || key == "dynamic" || key in section.volatileFields

    private fun isSecret(key: String) = SecretKeys.isSecret(key) || key in SCRIPT_BODIES

    private fun canonical(value: String) = when (value) {
        "yes" -> "true"
        "no" -> "false"
        else -> value
    }

    private fun keyOf(section: SectionId, fields: Map<String, String>): String = when (section.kind) {
        SectionKind.SINGLETON -> "*"
        else -> section.keyFields.mapNotNull { fields[it]?.takeIf(String::isNotEmpty) }.joinToString("|")
    }

    companion object {
        const val SECRET_PREFIX = "secret:"
        /** نصوص قد تحمل كلمات مرور ضمنها؛ تُحفظ بصمتها فقط. */
        private val SCRIPT_BODIES = setOf("source", "on-event", "on-login", "on-logout", "on-up", "on-down")
    }
}
