package ps.mgtik.hotspot.data.repository

import ps.mgtik.hotspot.core.result.ApiError
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.core.result.map
import ps.mgtik.hotspot.data.userman.UmSession
import ps.mgtik.hotspot.data.userman.UmUnits
import ps.mgtik.hotspot.data.userman.UserManSource
import ps.mgtik.hotspot.domain.model.TrackedSession
import ps.mgtik.hotspot.domain.model.UserSessionStats
import ps.mgtik.hotspot.domain.repository.IRouterStateManager
import ps.mgtik.hotspot.domain.repository.ISessionHistoryRepository
import ps.mgtik.hotspot.domain.usecase.RouterTimeAxis
import javax.inject.Inject
import javax.inject.Singleton

/** سجل الجلسات من User Manager على الراوتر (لا تخزين سحابي). الأوقات تُحوَّل بمحور وقت الراوتر ([RouterTimeAxis]). */
@Singleton
class SessionHistoryRepositoryImpl @Inject constructor(
    private val userMan: UserManSource,
    private val routerState: IRouterStateManager
) : ISessionHistoryRepository {

    override suspend fun getUserStats(username: String): AppResult<UserSessionStats?> {
        // إحصاءات تراكمية لا يحتاجها المستخدم لحظة الفتح: تُؤجَّل حتى تخلو جدولة القراءات (الجلسة الحيّة والأساسيات أولاً) بسقف انتظار
        userMan.reads.awaitQuiet()
        // المسار الأساسي: عدّادات صف المستخدم نفسها (ما يعرضه User Manager)، طلب واحد مرشَّح. لا مسح لجلساته إلا إن لم تدعمها اللهجة.
        val config = routerState.status.value.config.takeIf { it.host.isNotBlank() }
            ?: return AppResult.Error(ApiError.routerNotConfigured())
        val row = userMan.userRowStatsShared(config, username)
        val rowData = (row as? AppResult.Success)?.data
        if (rowData != null) return AppResult.Success(rowStatsOf(username, rowData))
        // بديل: تُحسب من **كل** جلسات المستخدم المنتهية (نُقلت كلها أصلاً في القراءة المشتركة). كان يُقتطع 500 فتُحسب إحصاءات مبتورة
        return readClosedAll(username).map { rows -> statsOf(username, rows) }
    }

    override suspend fun getSessionHistory(username: String, limit: Int): AppResult<List<TrackedSession>> =
        readClosedRecent(username, limit.coerceAtLeast(1)).map { it.sortedByDescending { s -> s.startedAtMs } }

    /** كل الجلسات المنتهية للمستخدم (قراءة المستخدم المشتركة مع تحليل النشاط)؛ لمن يحتاج الإجمالي لا النافذة. */
    private suspend fun readClosedAll(username: String): AppResult<List<TrackedSession>> {
        val config = routerState.status.value.config.takeIf { it.host.isNotBlank() }
            ?: return AppResult.Error(ApiError.routerNotConfigured())
        return userMan.userSessionsShared(config, username).map { read ->
            val axis = RouterTimeAxis.of(read.routerClockSeconds, System.currentTimeMillis() / 1000)
            read.sessions.filter { !it.isLive }.mapNotNull { toTracked(it, axis) }
        }
    }

    /**
     * أحدث [limit] جلسة منتهية. حين أثبت الفحص صحة الاستعلام الزمني على هذا الراوتر ([UmCapabilities.timeFilterTrusted]) تُجلب
     * بنوافذ متدرجة **مرشَّحة على الراوتر** ([HISTORY_WINDOWS_DAYS]) وتتوقف عند أول نافذة تكفي (الأحدث أولاً فهي أحدث N فعلاً)؛
     * وإلا (أو لم تكفِ أكبر نافذة) فقراءة المستخدم الكاملة المشتركة كما كانت. لا نتيجة ناقصة بصمت في أي حال.
     */
    private suspend fun readClosedRecent(username: String, limit: Int): AppResult<List<TrackedSession>> {
        val config = routerState.status.value.config.takeIf { it.host.isNotBlank() }
            ?: return AppResult.Error(ApiError.routerNotConfigured())
        val caps = userMan.capabilitiesOf(config)
        val key = caps.timeFilterKey
        if (caps.timeFilterTrusted && key != null) {
            for (days in HISTORY_WINDOWS_DAYS) {
                val r = userMan.userSessionsWindowShared(config, username, key, days)
                if (r is AppResult.Error) return AppResult.Error(r.error)
                val read = (r as? AppResult.Success)?.data ?: break
                val axis = RouterTimeAxis.of(read.routerClockSeconds, System.currentTimeMillis() / 1000)
                val closed = read.sessions.filter { !it.isLive }.mapNotNull { toTracked(it, axis) }
                if (HistoryWindowPlan.enough(closed.size, limit)) return AppResult.Success(closed.sortedByDescending { it.startedAtMs }.take(limit))
            }
        }
        return readClosedAll(username).map { all -> all.sortedByDescending { it.startedAtMs }.take(limit) }
    }

    private fun toTracked(s: UmSession, axis: RouterTimeAxis?): TrackedSession? {
        val startRouter = UmUnits.parseRouterDateTime(s.startedRaw) ?: return null
        // ساعة الراوتر غير مقروءة: نعدّ نصوصه UTC ونعلّم البداية «تقديرية» بدل إخفاء الجلسة
        val toEpochMs = { r: Long -> (axis?.toEpoch(r) ?: r) * 1000 }
        val started = toEpochMs(startRouter)
        val ended = UmUnits.parseRouterDateTime(s.endedRaw)?.let(toEpochMs)
        val lastAcct = UmUnits.parseRouterDateTime(s.lastAccountingRaw)?.let(toEpochMs)
        return TrackedSession(
            sessionKey = s.acctSessionId.ifBlank { s.id },
            username = s.username, macAddress = s.macAddress, address = s.address, server = "",
            profile = null,
            startedAtMs = started, startEstimated = axis == null,
            lastSeenAtMs = ended ?: lastAcct ?: started,
            lastUptimeSeconds = s.uptimeSeconds,
            lastRawUpload = s.uploadBytes, lastRawDownload = s.downloadBytes,
            uploadBytes = s.uploadBytes, downloadBytes = s.downloadBytes,
            endedAtMs = ended ?: lastAcct ?: started,
            endReason = null,
            endEstimated = ended == null
        )
    }

    private fun rowStatsOf(username: String, r: ps.mgtik.hotspot.data.userman.UmUserRowStats): UserSessionStats? {
        if (!r.hasUsage) return null
        val seenAtMs = UmUnits.parseRouterDateTime(r.lastSeenRaw)?.let { raw ->
            (RouterTimeAxis.of(r.routerClockSeconds, System.currentTimeMillis() / 1000)?.toEpoch(raw) ?: raw) * 1000
        }
        return UserSessionStats(
            username = username,
            totalUptimeSeconds = r.uptimeSeconds ?: 0L,
            totalUploadBytes = r.uploadBytes ?: 0L,
            totalDownloadBytes = r.downloadBytes ?: 0L,
            closedSessionCount = 0L,
            lastSeenAtMs = seenAtMs,
            lastSessionDurationSeconds = null,
            trackingSinceMs = null,
            includesLive = true,
            sessionCountKnown = false
        )
    }

    private fun statsOf(username: String, closed: List<TrackedSession>): UserSessionStats? {
        if (closed.isEmpty()) return null
        val last = closed.maxByOrNull { it.endedAtMs ?: it.startedAtMs }
        return UserSessionStats(
            username = username,
            totalUptimeSeconds = closed.sumOf { it.durationSeconds },
            totalUploadBytes = closed.sumOf { it.uploadBytes },
            totalDownloadBytes = closed.sumOf { it.downloadBytes },
            closedSessionCount = closed.size.toLong(),
            lastSeenAtMs = last?.lastSeenAtMs,
            lastSessionDurationSeconds = last?.durationSeconds,
            trackingSinceMs = closed.minOf { it.startedAtMs }
        )
    }

    private companion object {
        /** نوافذ البحث التدريجي عن أحدث الجلسات (أيام)؛ بعدها القراءة الكاملة. */
        val HISTORY_WINDOWS_DAYS = intArrayOf(30, 180)
    }
}

/** قاعدة نقية: هل نتيجة نافذة زمنية تكفي لتمثّل أحدث [limit] جلسة؟ (الأحدث أولاً: يكفي أن تحوي [limit] على الأقل). */
internal object HistoryWindowPlan {
    fun enough(closedInWindow: Int, limit: Int): Boolean = closedInWindow >= limit
}
