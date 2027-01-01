package ps.mgtik.hotspot.domain.advertising

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import java.util.concurrent.ConcurrentHashMap

/**
 * AdvertisingManager - عمليات الوحدة كما تراها الواجهة، فوق [AdPageEngine] (الراوتر) و[AdRecordStore]/[AdTemplateStore] (محلي).
 * يدير عدداً غير محدود من الإعلانات على الراوتر نفسه، كلٌّ في Block مستقل داخل صفحة Login الحالية (لا إعادة إنشاء للصفحة أبداً).
 * الراوتر هو مصدر حقيقة حالة التركيب: السجل المحلي يُحدَّث بعد كل عملية ناجحة أو اكتشاف، لا قبلها،
 * وفشل العملية لا يغيّر السجل إلا لتسجيل حالة ثابتة (تعديل خارجي / Block تالف).
 */
class AdvertisingManager(
    private val gw: AdPageGateway,
    private val engine: AdPageEngine,
    private val store: AdRecordStore,
    private val templates: AdTemplateStore,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val newId: () -> String = { "AD-" + java.util.UUID.randomUUID().toString().replace("-", "").take(8) }
) {
    data class Refreshed(val ad: StoredAd, val detection: AdDetection)
    /** نتيجة فحص كل الإعلانات بقراءة واحدة: [unknownIds] = Blocks على الصفحة بلا سجل محلي (من جهاز آخر أو يتيمة). */
    data class RefreshedAll(val ads: List<Refreshed>, val unknownIds: List<String>)

    /** مسار Login لكل راوتر في الذاكرة: تفادي إعادة استعلام الراوتر عن الـ profile في كل عملية. */
    private val pathCache = ConcurrentHashMap<String, String>()

    fun observe(): Flow<List<StoredAd>> = store.observe(gw.routerKey())

    /** قوالب المستخدم فقط؛ المدمجة من [AdTemplates.builtIn]. */
    fun observeTemplates(): Flow<List<AdTemplate>> = templates.observe()

    // ───────────── الإعلانات ─────────────

    /** إنشاء محلي فقط (للمعاينة قبل التركيب): لا يلمس الراوتر. */
    suspend fun create(name: String, spec: AdSpec): StoredAd {
        validate(name, spec)
        val now = clockMs()
        val ad = StoredAd(
            AdRecord(newId(), gw.routerKey(), name.trim(), spec, true, null, null, 0, now, now, null),
            AdInstallStatus.NOT_INSTALLED, null, null
        )
        store.save(ad)
        return ad
    }

    /** نسخة محلية غير مركّبة من إعلان (لا تلمس الراوتر). تبدأ معطّلة العدّادات بحسب رمز تعيين جديد. */
    suspend fun duplicate(id: String, copyName: String): StoredAd {
        val src = need(id)
        return create(copyName, src.record.spec)
    }

    suspend fun refresh(id: String): Refreshed {
        val ad = need(id)
        val d = try { engine.detect(target(ad.loginPath), id, ad.record) } catch (e: AdException) { noteFailure(ad, e); throw e }
        val updated = ad.copy(installStatus = d.status, lastCheckedAt = clockMs())
        store.save(updated)
        return Refreshed(updated, d)
    }

    /** يفحص كل إعلانات الراوتر بقراءة واحدة للصفحة. قائمة فارغة من الإعلانات ⇒ لا اتصال بالراوتر. */
    suspend fun refreshAll(): RefreshedAll {
        val ads = store.observe(gw.routerKey()).first()
        if (ads.isEmpty()) return RefreshedAll(emptyList(), emptyList())
        val t = try { target(ads.firstOrNull { it.loginPath != null }?.loginPath) } catch (e: AdException) { noteFailure(ads.first(), e); throw e }
        val all = try { engine.detectMany(t, ads.map { it.record.id to it.record }) } catch (e: AdException) { noteFailure(ads.first(), e); throw e }
        val now = clockMs()
        val out = ads.map { ad ->
            val d = all.byId.getValue(ad.record.id)
            val updated = ad.copy(installStatus = d.status, lastCheckedAt = now)
            store.save(updated)
            Refreshed(updated, d)
        }
        return RefreshedAll(out, all.unknownIds)
    }

    /** تركيب / إصلاح (Repair = تركيب لإعلان MISSING). Block معدَّل خارجياً يتطلب [confirmOverwriteModified]. */
    suspend fun install(id: String, confirmOverwriteModified: Boolean = false): StoredAd {
        val ad = need(id)
        validate(ad.record.name, ad.record.spec)
        return apply(ad, bodyFor(ad.record), confirmOverwriteModified)
    }

    /** تعديل الاسم والمواصفة: محلي فقط إن لم يكن مركباً، وإلا يُستبدل الـ Block على الراوتر ثم يُحفظ التعديل (بلا مسّ بقية الصفحة). */
    suspend fun update(id: String, name: String, spec: AdSpec, confirmOverwriteModified: Boolean = false): StoredAd {
        validate(name, spec)
        val ad = need(id)
        val updated = ad.copy(record = ad.record.copy(name = name.trim(), spec = spec, updatedAt = clockMs()))
        if (ad.record.installedAt == null) { store.save(updated); return updated }
        return apply(updated, bodyFor(updated.record), confirmOverwriteModified)
    }

    /** إيقاف/تفعيل بلا حذف: يستبدل الـ Block بتعليق خامل (الصفحة لا تتأثر) ويعيده عند التفعيل. */
    suspend fun setEnabled(id: String, enabled: Boolean, confirmOverwriteModified: Boolean = false): StoredAd {
        val ad = need(id)
        val updated = ad.copy(record = ad.record.copy(enabled = enabled, updatedAt = clockMs()))
        if (ad.record.installedAt == null) { store.save(updated); return updated }
        return apply(updated, bodyFor(updated.record), confirmOverwriteModified)
    }

    /** يرفع رمز إعادة التعيين فيعود الإعلان للظهور لكل الزوار الذين أغلقوه أو أخفوه أو بلغوا سقف مشاهداته. */
    suspend fun resetViews(id: String, confirmOverwriteModified: Boolean = false): StoredAd {
        val ad = need(id)
        val r = ad.record.spec.rules
        val next = if (r.resetToken >= AdLimits.RESET_TOKEN.last) AdLimits.RESET_TOKEN.first else r.resetToken + 1
        return update(id, ad.record.name, ad.record.spec.copy(rules = r.copy(resetToken = next)), confirmOverwriteModified)
    }

    /** يحذف Block الإعلان من الراوتر فقط (الإعدادات المحلية تبقى لإعادة التركيب). */
    suspend fun removeFromRouter(id: String, confirmOverwriteModified: Boolean = false): StoredAd =
        apply(need(id), null, confirmOverwriteModified)

    /** يحذف Block بلا سجل محلي (اكتُشف عبر [refreshAll]). يتطلب تأكيداً لأنه قد يخص جهازاً آخر. */
    suspend fun removeUnknown(id: String, confirmed: Boolean) {
        if (!confirmed) throw AdException(AdErr.NEEDS_CONFIRM, "removing an unknown advertisement block needs confirmation")
        if (store.find(gw.routerKey(), id) != null) throw AdException(AdErr.INVALID, "advertisement is registered locally")
        engine.apply(target(null), id, null, null, confirmOverwriteModified = true)
    }

    /** حذف السجل المحلي؛ مرفوض ما دام الإعلان مركباً (حتى لا يبقى Block يتيم على الراوتر). */
    suspend fun deleteLocal(id: String) {
        val ad = need(id)
        if (ad.record.installedAt != null) throw AdException(AdErr.INVALID, "remove the advertisement from the router first")
        store.delete(gw.routerKey(), id)
    }

    /** استعادة الصفحة الأصلية المحفوظة قبل أول تدخل (تكتب فوق الحالية؛ تتطلب تأكيداً). */
    suspend fun restoreOriginalPage(confirmed: Boolean): Boolean = engine.restoreOriginal(target(null), confirmed)

    /** المرشّحون لملف Login (للواجهة عند وجود أكثر من مجلد). */
    suspend fun loginCandidates(): AdLoginResolver.Resolution = gw.resolveLogin()

    /** اختيار ملف Login صراحةً عند الالتباس؛ يُقبل فقط ما ثبت وجوده على الراوتر الآن. */
    suspend fun selectLoginPage(path: String) {
        val known = when (val r = gw.resolveLogin()) {
            is AdLoginResolver.Resolution.Resolved -> listOf(r.candidate.path)
            is AdLoginResolver.Resolution.Ambiguous -> r.candidates.map { it.path }
            else -> emptyList()
        }
        if (path !in known) throw AdException(AdErr.INVALID, "not a login page of this router: $path")
        pathCache[gw.routerKey()] = path
    }

    // ───────────── القوالب ─────────────

    suspend fun template(id: String, texts: TemplateTexts = TemplateTexts.AR): AdTemplate? =
        if (id.startsWith(AdTemplates.PREFIX)) AdTemplates.find(id, texts) else templates.find(id)

    /** يحفظ قالب مستخدم من مواصفة (محتواها يصبح المحتوى النموذجي). [existingId] لتحديث قالب قائم. المدمج لا يُعدَّل. */
    suspend fun saveTemplate(name: String, spec: AdSpec, existingId: String? = null): AdTemplate {
        val n = name.trim()
        if (n.isEmpty() || n.length > AdLimits.MAX_NAME) throw AdException(AdErr.INVALID, "BAD_NAME")
        if (existingId != null && existingId.startsWith(AdTemplates.PREFIX)) throw AdException(AdErr.INVALID, "built-in templates are read-only")
        val issues = AdValidator.validate(spec.copy(templateId = null))
        if (issues.isNotEmpty()) throw AdException(AdErr.INVALID, issues.joinToString(","))
        val now = clockMs()
        val prev = existingId?.let { templates.find(it) }
        val id = existingId ?: ("tpl-" + newId().removePrefix("AD-"))
        val t = AdTemplate(id, false, n, null, spec.copy(templateId = id), prev?.createdAt ?: now, now)
        templates.save(t)
        return t
    }

    suspend fun deleteTemplate(id: String) {
        if (id.startsWith(AdTemplates.PREFIX)) throw AdException(AdErr.INVALID, "built-in templates cannot be deleted")
        templates.delete(id)
    }

    // ───────────── داخلي ─────────────
    private fun validate(name: String, spec: AdSpec) {
        val issues = AdValidator.validate(spec)
        if (issues.isNotEmpty()) throw AdException(AdErr.INVALID, issues.joinToString(","))
        if (name.trim().length > AdLimits.MAX_NAME) throw AdException(AdErr.INVALID, "BAD_NAME")
    }

    private fun bodyFor(r: AdRecord): String =
        if (r.enabled) AdRenderer.render(r.id, r.spec) else AdBlockCodec.DISABLED_BODY

    private suspend fun need(id: String): StoredAd =
        store.find(gw.routerKey(), id) ?: throw AdException(AdErr.NO_RECORD, "unknown advertisement $id")

    /** [body] = null يحذف الـ Block. السجل لا يُحفظ إلا بعد نجاح الكتابة والتحقق. */
    private suspend fun apply(ad: StoredAd, body: String?, confirm: Boolean): StoredAd {
        val t = try { target(ad.loginPath) } catch (e: AdException) { noteFailure(ad, e); throw e }
        val res = try { engine.apply(t, ad.record.id, body, ad.record, confirm) } catch (e: AdException) { noteFailure(ad, e); throw e }
        val now = clockMs()
        val r = ad.record
        val saved = if (body == null) {
            ad.copy(
                record = r.copy(installedHash = null, hostHash = null, revision = 0, installedAt = null, updatedAt = now),
                installStatus = AdInstallStatus.NOT_INSTALLED, loginPath = t.path, lastCheckedAt = now
            )
        } else {
            val rev = if (res.changed || r.installedAt == null) r.revision + 1 else r.revision
            ad.copy(
                record = r.copy(installedHash = res.bodyHash, hostHash = res.hostHash, revision = rev, updatedAt = now, installedAt = r.installedAt ?: now),
                installStatus = when { !r.enabled -> AdInstallStatus.DISABLED; rev > 1 -> AdInstallStatus.UPDATED; else -> AdInstallStatus.INSTALLED },
                loginPath = t.path, lastCheckedAt = now
            )
        }
        store.save(saved)
        return saved
    }

    private suspend fun noteFailure(ad: StoredAd, e: AdException) {
        if (e.code == AdErr.PAGE_NOT_FOUND || e.code == AdErr.AMBIGUOUS_PAGE || e.code == AdErr.NO_SERVER) pathCache.remove(gw.routerKey())
        val st = when (e.code) {
            AdErr.MODIFIED_EXTERNALLY -> AdInstallStatus.MODIFIED_EXTERNALLY
            AdErr.CORRUPT_BLOCK -> AdInstallStatus.ERROR
            else -> null
        }
        if (st != null && st != ad.installStatus) store.save(ad.copy(installStatus = st, lastCheckedAt = clockMs()))
    }

    private suspend fun target(preferred: String?): AdPageEngine.Target {
        val key = gw.routerKey()
        pathCache[key]?.let { return AdPageEngine.Target(key, it) }
        val path = when (val r = gw.resolveLogin()) {
            is AdLoginResolver.Resolution.Resolved -> r.candidate.path
            is AdLoginResolver.Resolution.Ambiguous ->
                r.candidates.firstOrNull { it.path == preferred }?.path
                    ?: throw AdException(AdErr.AMBIGUOUS_PAGE, "several login pages: " + r.candidates.joinToString { it.path })
            is AdLoginResolver.Resolution.NoServer -> throw AdException(AdErr.NO_SERVER, "no enabled hotspot server on the router")
            is AdLoginResolver.Resolution.NoFile ->
                throw AdException(AdErr.PAGE_NOT_FOUND, "login.html not found; expected: " + r.expectedPaths.joinToString())
        }
        pathCache[key] = path
        return AdPageEngine.Target(key, path)
    }
}
