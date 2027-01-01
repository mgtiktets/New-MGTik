package ps.mgtik.hotspot.ui.viewmodel

import ps.mgtik.hotspot.domain.advertising.*

/**
 * مسودة المحرر: اسم + [AdSpec] تُعدَّل بالنسخ (copy) ولا تُحفظ إلا بعد اجتياز [AdValidator].
 * كل التعديلات المركبة (إجراءات، رسائل الشريط، تطبيق قالب) هنا لتُختبر بلا واجهة.
 */
data class AdDraft(val name: String, val spec: AdSpec) {
    val issues: List<AdValidator.Issue> get() = AdValidator.validate(spec) + if (name.trim().length > AdLimits.MAX_NAME) listOf(AdValidator.Issue.FIELD_TOO_LONG) else emptyList()
    val isValid: Boolean get() = issues.isEmpty()
    val warnings: List<AdAdvisor.Warning> get() = AdAdvisor.warnings(spec)
    fun previewHtml(): String? = AdPreview.page(spec)

    fun content(f: (AdContent) -> AdContent) = copy(spec = spec.copy(content = f(spec.content)))
    fun appearance(f: (AdAppearance) -> AdAppearance) = copy(spec = spec.copy(appearance = f(spec.appearance)))
    fun behavior(f: (AdBehavior) -> AdBehavior) = copy(spec = spec.copy(behavior = f(spec.behavior)))
    fun rules(f: (AdDisplayRules) -> AdDisplayRules) = copy(spec = spec.copy(rules = f(spec.rules)))
    fun placement(p: AdPlacement) = copy(spec = spec.copy(placement = p))

    /** يطبّق قالباً (مدمجاً أو للمستخدم) محتفظاً بمحتوى الإعلان الحالي. */
    fun applyTemplate(t: AdTemplate) = copy(spec = spec.withTemplate(t))

    // ── الإجراءات ──
    fun addAction(type: AdActionType, label: String): AdDraft {
        if (spec.actions.size >= AdLimits.MAX_ACTIONS) return this
        val id = (1..AdLimits.MAX_ACTIONS + 1).map { "a$it" }.first { c -> spec.actions.none { it.id == c } }
        val a = when (type) {
            AdActionType.CLOSE -> AdAction(id, type, label, AdActionLook.SECONDARY)
            AdActionType.HIDE -> AdAction(id, type, label, AdActionLook.LINK, hideMinutes = 1440)
            AdActionType.LINK -> AdAction(id, type, label, url = "https://")
            AdActionType.LEARN_MORE -> AdAction(id, type, label, AdActionLook.SECONDARY)
            AdActionType.CALL -> AdAction(id, type, label, phone = "")
            AdActionType.WHATSAPP -> AdAction(id, type, label, phone = "", message = "")
        }
        return copy(spec = spec.copy(actions = spec.actions + a))
    }

    fun updateAction(id: String, f: (AdAction) -> AdAction) = copy(spec = spec.copy(actions = spec.actions.map { if (it.id == id) f(it) else it }))
    fun removeAction(id: String) = copy(spec = spec.copy(actions = spec.actions.filter { it.id != id }))
    fun moveAction(id: String, delta: Int): AdDraft {
        val i = spec.actions.indexOfFirst { it.id == id }
        val j = i + delta
        if (i < 0 || j !in spec.actions.indices) return this
        val l = spec.actions.toMutableList(); val a = l.removeAt(i); l.add(j, a)
        return copy(spec = spec.copy(actions = l))
    }

    // ── رسائل الشريط ──
    fun setMessage(index: Int, text: String) = content { c -> c.copy(messages = c.messages.toMutableList().also { if (index in it.indices) it[index] = text }) }
    fun addMessage() = if (spec.content.messages.size >= AdLimits.MAX_MESSAGES) this else content { it.copy(messages = it.messages + "") }
    fun removeMessage(index: Int) = content { c -> c.copy(messages = c.messages.filterIndexed { i, _ -> i != index }.ifEmpty { listOf("") }) }

    companion object {
        fun from(t: AdTemplate, name: String = "") = AdDraft(name, t.instantiate())
        fun from(r: AdRecord) = AdDraft(r.name, r.spec)
    }
}
