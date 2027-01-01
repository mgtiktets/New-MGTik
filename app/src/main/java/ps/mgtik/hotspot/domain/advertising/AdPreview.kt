package ps.mgtik.hotspot.domain.advertising

/**
 * معاينة واقعية: صفحة Login نموذجية يُحقن فيها الإعلان بنفس [AdBlockCodec] و[AdRenderer] وسكربت [AdRuntime] المستعملة في التركيب.
 * المعاينة تتجاوز شروط العرض (التكرار/الجدول/الإخفاء) ولا تحفظ شيئاً، فيظهر الإعلان دائماً عند «إعادة التشغيل».
 * لا تثبت نجاح التركيب على الراوتر ولا تلمسه.
 */
object AdPreview {
    private val MOCK = listOf(
        "<!DOCTYPE html>",
        "<html dir=\"rtl\"><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width, initial-scale=1\"><title>Login</title>",
        "<style>body{font-family:Tahoma,Arial,sans-serif;background:#eceff1;margin:0;display:flex;justify-content:center;padding-top:72px}",
        ".card{background:#fff;border-radius:12px;padding:24px;width:min(320px,90vw);box-shadow:0 2px 10px rgba(0,0,0,.15)}",
        "input{width:100%;padding:10px;margin:6px 0 12px;border:1px solid #b0bec5;border-radius:6px;box-sizing:border-box}",
        "button.go{width:100%;padding:11px;background:#2e7d32;color:#fff;border:0;border-radius:6px;font-size:16px}</style></head>",
        "<body><div class=\"card\"><h3>تسجيل الدخول</h3><form name=\"login\" onsubmit=\"return false\">",
        "<input name=\"username\" placeholder=\"اسم المستخدم\"><input name=\"password\" type=\"password\" placeholder=\"كلمة المرور\">",
        "<button class=\"go\" type=\"submit\">دخول</button></form></div>",
        "</body></html>"
    ).joinToString("\n")

    const val PREVIEW_ID = "PREVIEW"

    /** null إن كانت الإعدادات غير صالحة (لا معاينة لإعداد لا يمكن تركيبه). */
    fun page(spec: AdSpec): String? {
        if (AdValidator.validate(spec).isNotEmpty()) return null
        val edit = AdBlockCodec.upsert(MOCK, PREVIEW_ID, AdRenderer.render(PREVIEW_ID, spec, preview = true))
        return (edit as? AdBlockCodec.Edit.Ok)?.html
    }

    /** معاينة بالمحتوى النموذجي للقالب (معرض القوالب) — تتجاوز فحص الصور/الروابط النموذجية لأنها صالحة بنيوياً. */
    fun page(t: AdTemplate): String? = page(t.spec)
}
