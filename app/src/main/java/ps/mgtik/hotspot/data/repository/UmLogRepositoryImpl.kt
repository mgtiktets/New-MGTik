package ps.mgtik.hotspot.data.repository

import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ps.mgtik.hotspot.core.result.ApiError
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.data.userman.UserManSource
import ps.mgtik.hotspot.domain.model.UmLogBatch
import ps.mgtik.hotspot.domain.model.UmLogRaw
import ps.mgtik.hotspot.domain.model.UserActivityAnalysis
import ps.mgtik.hotspot.domain.repository.IRouterStateManager
import ps.mgtik.hotspot.domain.repository.IUmLogRepository
import ps.mgtik.hotspot.domain.usecase.UmLogParser
import ps.mgtik.hotspot.domain.usecase.UmLogQuery
import ps.mgtik.hotspot.domain.usecase.UmLogSearch
import ps.mgtik.hotspot.domain.usecase.UmLogSearchResult
import ps.mgtik.hotspot.domain.usecase.UserActivityAnalyzer
import javax.inject.Inject
import javax.inject.Singleton

/**
 * قراءة UM Log: Logs (بحث بطلب المستخدم فقط) ومساحة المستخدم (سجل مستخدم واحد) عبر المنسّق المشترك (TTL ودمج الطلبات).
 * الذاكرة فقط: لا تخزين دائم. لا ترقيم من الراوتر (RouterOS API بلا offset/limit)، ولا مقارنة زمنية مثبتة على v6.
 */
@Singleton
class UmLogRepositoryImpl @Inject constructor(
    private val userMan: UserManSource,
    private val routerState: IRouterStateManager
) : IUmLogRepository {

    private class Cached(val raw: UmLogRaw, val batch: UmLogBatch, val host: String)

    /**
     * بحث السجل: يُنفَّذ بضغط المستخدم فقط. القراءة عبر المنسّق المشترك (دمج الطلبات الجارية + TTL)، والمرشحات المثبتة تُدفع للراوتر،
     * والتحليل والتصفية المحلية خارج الخيط الرئيسي. فشل قابل لإعادة المحاولة يُعاد مرة واحدة.
     */
    override suspend fun search(query: UmLogQuery, forceRefresh: Boolean): AppResult<UmLogSearchResult> {
        val config = routerState.status.value.config.takeIf { it.host.isNotBlank() }
            ?: return AppResult.Error(ApiError.routerNotConfigured())
        val q = query.normalized()
        var res = userMan.searchLogShared(config, q.username, q.rawType, forceRefresh)
        if (res is AppResult.Error && res.error.retryable) {
            delay(RETRY_DELAY_MS)
            res = userMan.searchLogShared(config, q.username, q.rawType, forceRefresh)
        }
        return when (res) {
            is AppResult.Success -> {
                val snap = res.data
                AppResult.Success(withContext(Dispatchers.Default) {
                    UmLogSearch.run(snap.data, q, System.currentTimeMillis() / 1000, snap.readAtMillis, java.time.ZoneId.systemDefault())
                })
            }
            is AppResult.Error -> AppResult.Error(res.error)
            is AppResult.Loading -> AppResult.Loading
        }
    }

    /**
     * سجل مستخدم واحد: سجل كامل حديث مقروء أصلاً (شاشة Logs) يُستعمل بلا قراءة؛ وإلا يُقرأ سجل هذا المستخدم وحده
     * (مرشَّح على الراوتر حيث تسمح اللهجة) عبر منسّق القراءات المشتركة ([UserManSource.readUserLogShared]):
     * دمج الطلبات الجارية بين الشاشات، TTL، إبطال بالوسوم عند كتابة جلسات/مستخدمين، وتنظيف تلقائي. لا كاش خاص هنا.
     */
    private suspend fun readForUser(username: String, forceRefresh: Boolean): AppResult<Cached> {
        val config = routerState.status.value.config.takeIf { it.host.isNotBlank() }
            ?: return AppResult.Error(ApiError.routerNotConfigured())
        var res = userMan.readUserLogShared(config, username, forceRefresh)
        if (res is AppResult.Error && res.error.retryable) {
            delay(RETRY_DELAY_MS)
            res = userMan.readUserLogShared(config, username, forceRefresh)
        }
        return when (res) {
            is AppResult.Success -> {
                val snap = res.data
                // وقت القراءة الفعلي (قد تكون من الكاش المشترك): تحليل النشاط يُقاس «الآن» بحسبه لا بوقت هذا الاستدعاء
                AppResult.Success(Cached(snap.data, UmLogParser.parse(snap.data, nowEpochSeconds = System.currentTimeMillis() / 1000, readAtMillis = snap.readAtMillis), config.host))
            }
            is AppResult.Error -> AppResult.Error(res.error)
            is AppResult.Loading -> AppResult.Loading
        }
    }

    override suspend fun readUserActivity(username: String, forceRefresh: Boolean): AppResult<UserActivityAnalysis> {
        // تحليل النشاط إحصائي: يُؤجَّل حتى تخلو جدولة القراءات فلا يزاحم الجلسة الحيّة والبيانات الأساسية (بسقف انتظار)
        userMan.reads.awaitQuiet()
        val log = when (val r = readForUser(username, forceRefresh)) {
            is AppResult.Success -> r.data
            is AppResult.Error -> return AppResult.Error(r.error)
            is AppResult.Loading -> return AppResult.Loading
        }
        val config = routerState.status.value.config.takeIf { it.host.isNotBlank() }
            ?: return AppResult.Error(ApiError.routerNotConfigured())
        var sessions = userMan.userSessions(config, username, forceRefresh)
        if (sessions is AppResult.Error && sessions.error.retryable) {
            delay(RETRY_DELAY_MS)
            sessions = userMan.userSessions(config, username, forceRefresh)
        }
        return when (sessions) {
            is AppResult.Success -> AppResult.Success(
                UserActivityAnalyzer.analyze(
                    username = username,
                    batch = log.batch,
                    sessions = sessions.data,
                    routerNowSeconds = log.raw.routerNowSeconds,
                    nowEpochSeconds = System.currentTimeMillis() / 1000,
                    zone = java.time.ZoneId.systemDefault()
                )
            )
            is AppResult.Error -> AppResult.Error(sessions.error)
            is AppResult.Loading -> AppResult.Loading
        }
    }

    private companion object {
        const val RETRY_DELAY_MS = 1_500L
    }
}
