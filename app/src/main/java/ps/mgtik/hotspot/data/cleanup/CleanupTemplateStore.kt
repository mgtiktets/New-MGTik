package ps.mgtik.hotspot.data.cleanup

import ps.mgtik.hotspot.data.local.prefs.AppPreferences
import ps.mgtik.hotspot.domain.cleanup.CleanupScope
import ps.mgtik.hotspot.domain.cleanup.CleanupTarget
import ps.mgtik.hotspot.domain.cleanup.CleanupTemplate
import ps.mgtik.hotspot.domain.cleanup.CleanupTemplateCodec
import javax.inject.Inject
import javax.inject.Singleton

/** تخزين قوالب الفلاتر محلياً (SharedPreferences عبر AppPreferences). لا Room: لا ترحيل مخطط لقوالب نصية صغيرة. */
@Singleton
class CleanupTemplateStore @Inject constructor(private val prefs: AppPreferences) {
    fun all(): List<CleanupTemplate> = CleanupTemplateCodec.decode(prefs.cleanupTemplates())

    fun forTarget(target: CleanupTarget): List<CleanupTemplate> = all().filter { it.target == target }.sortedBy { it.name.lowercase() }

    /** كل قوالب التبويب (User Manager أو Router) مرتبة بالنوع ثم الاسم. */
    fun forScope(scope: CleanupScope): List<CleanupTemplate> =
        all().filter { it.target.scope == scope }.sortedWith(compareBy<CleanupTemplate>({ it.target.ordinal }, { it.name.lowercase() }))

    fun save(t: CleanupTemplate) = prefs.setCleanupTemplates(CleanupTemplateCodec.encode(CleanupTemplateCodec.upsert(all(), t)))

    fun delete(target: CleanupTarget, name: String) = prefs.setCleanupTemplates(CleanupTemplateCodec.encode(CleanupTemplateCodec.remove(all(), target, name)))
}
