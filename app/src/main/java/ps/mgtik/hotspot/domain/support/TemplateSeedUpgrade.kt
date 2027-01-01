package ps.mgtik.hotspot.domain.support

/**
 * ترقية نصوص القوالب الافتراضية لمن زُرعت لديه نسخة سابقة (دالة نقية).
 * لا يُرقَّى إلا قالب بقيت صيغه مطابقة تماماً للنص الافتراضي السابق: ما عدّله المستخدم أو حذفه لا يُمسّ.
 */
object TemplateSeedUpgrade {
    /** يعيد (معرّف القالب → الصيغ الجديدة) للقوالب الواجب ترقيتها فقط. */
    fun plan(installed: Map<String, Map<String, String>>, previous: TemplateBundle, current: TemplateBundle): Map<String, Map<String, String>> {
        val old = previous.templates.associate { it.id to it.variants.trimmed() }
        return current.templates.mapNotNull { t ->
            val have = installed[t.id]?.trimmed() ?: return@mapNotNull null
            val new = t.variants.trimmed()
            if (have == old[t.id] && have != new) t.id to new else null
        }.toMap()
    }

    private fun Map<String, String>.trimmed() = mapValues { it.value.trim() }
}
