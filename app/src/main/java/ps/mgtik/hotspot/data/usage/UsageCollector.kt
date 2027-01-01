package ps.mgtik.hotspot.data.usage

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.data.userman.ReadPriority
import ps.mgtik.hotspot.data.userman.UmSession
import ps.mgtik.hotspot.data.userman.UmSessionHistory
import ps.mgtik.hotspot.data.userman.UmUnits
import ps.mgtik.hotspot.data.userman.UserManSource
import ps.mgtik.hotspot.domain.model.RouterConnectionState
import ps.mgtik.hotspot.domain.repository.IRouterStateManager
import ps.mgtik.hotspot.domain.usage.SessionReading
import ps.mgtik.hotspot.domain.usage.UsageCollectionPolicy
import ps.mgtik.hotspot.domain.usage.UsageCycle
import ps.mgtik.hotspot.domain.usage.UsageCycleOutcome
import ps.mgtik.hotspot.domain.usage.UsageStore
import ps.mgtik.hotspot.domain.usecase.RouterTimeAxis
import java.time.Instant
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

/**
 * UsageCollector - يقرأ جلسات User Manager عبر [ps.mgtik.hotspot.data.userman.RouterReadCoordinator] (نفس المسار والكاش المشترك مع الشاشات،
 * بأولوية خلفية: لا اتصال مستقل ولا استعلام إضافي إن كانت قراءة حديثة موجودة) ثم يمرّر القراءات إلى [UsageCycle].
 *
 *  - زمن العيّنة = وقت قراءة جدول الجلسات نفسه (readAtMillis) لا وقت الاستدعاء، فقراءة من الكاش أقدم من آخر جمع تُرفض ولا تُحتسب ثانية.
 *  - إزاحة توقيت الراوتر من ساعته ([RouterTimeAxis]) إن قُرئت، وإلا آخر إزاحة محفوظة، وإلا إزاحة الجهاز.
 *  - لا يُفرض اتصال: إن لم يكن الراوتر متصلاً تُترك الدورة، والفجوة تُسجَّل «ناقصة» عند أول جمع لاحق (لا أصفار).
 *  - مصدر واحد: جلسات User Manager (تشمل مستخدمي Hotspot المصادَقين عبر RADIUS). لا مصدر Hotspot مستقل (قد يكرر الحساب).
 */
@Singleton
class UsageCollector @Inject constructor(
    private val userMan: UserManSource,
    private val routerState: IRouterStateManager,
    private val store: UsageStore
) {
    private val mutex = Mutex()

    sealed interface Result {
        data object NotConnected : Result
        data class Failed(val code: String) : Result
        data class Done(val outcome: UsageCycleOutcome, val sessionRows: Int, val readMs: Long) : Result
    }

    @Volatile var lastReadMs: Long? = null; private set
    @Volatile var lastSessionRows: Int? = null; private set

    /** الفاصل المقترح للدورة التالية بحسب كلفة آخر قراءة. */
    fun nextIntervalMs(): Long = UsageCollectionPolicy.nextIntervalMs(lastReadMs, lastSessionRows)

    suspend fun collectOnce(): Result = mutex.withLock {
        val status = routerState.status.value
        if (status.state != RouterConnectionState.CONNECTED || status.config.host.isBlank()) return Result.NotConnected
        try {
            val started = System.nanoTime()
            val sessionsSnap = when (val r = userMan.sessionsOverviewSnapshot(status.config, force = false, priority = ReadPriority.BACKGROUND)) {
                is AppResult.Success -> r.data
                is AppResult.Error -> return Result.Failed(r.error.code)
                else -> return Result.Failed("ERR_UNEXPECTED_CLIENT")
            }
            // ساعة الراوتر لحساب الإزاحة وبدء الجلسات (قراءة خفيفة مشتركة؛ فشلها لا يمنع الجمع: نعود لإزاحة محفوظة)
            val usersSnap = (userMan.usersOverviewSnapshot(status.config, force = false, priority = ReadPriority.BACKGROUND) as? AppResult.Success)?.data
            val readMs = if (sessionsSnap.fromCache) 0L else (System.nanoTime() - started) / 1_000_000L

            val sampleMs = sessionsSnap.readAtMillis
            val nowMs = System.currentTimeMillis()
            val ageSec = ((nowMs - (usersSnap?.readAtMillis ?: nowMs)) / 1000).coerceAtLeast(0L)
            val axis = RouterTimeAxis.of(usersSnap?.data?.routerNowSeconds?.plus(ageSec), nowMs / 1000)
            val deviceOffset = ZoneId.systemDefault().rules.getOffset(Instant.ofEpochMilli(sampleMs)).totalSeconds.toLong()

            val readings = UmSessionHistory.dedupe(sessionsSnap.data)
                .filter { it.username.isNotBlank() }
                .map { toReading(it, axis) }

            lastReadMs = readMs
            lastSessionRows = readings.size
            val outcome = UsageCycle.run(store, readings, sampleMs, axis?.offsetSeconds, deviceOffset, readMs)
            Result.Done(outcome, readings.size, readMs)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.Failed("ERR_USAGE_COLLECT")
        }
    }

    private fun toReading(s: UmSession, axis: RouterTimeAxis?): SessionReading {
        val startedRouter = UmUnits.parseRouterDateTime(s.startedRaw)
        return SessionReading(
            key = UmSessionHistory.identity(s),
            username = s.username.trim().lowercase(),
            uploadBytes = s.uploadBytes,
            downloadBytes = s.downloadBytes,
            live = s.isLive,
            startedEpochSec = if (axis != null && startedRouter != null) axis.toEpoch(startedRouter) else null
        )
    }
}
