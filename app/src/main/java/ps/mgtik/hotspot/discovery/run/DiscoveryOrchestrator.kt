package ps.mgtik.hotspot.discovery.run

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import ps.mgtik.hotspot.discovery.core.MergedDevice
import ps.mgtik.hotspot.discovery.id.IdentificationReport
import ps.mgtik.hotspot.discovery.id.Outcome
import ps.mgtik.hotspot.discovery.id.Level
import java.util.concurrent.atomic.AtomicBoolean

data class OrchestratorConfig(
    /** حدّ التوازي: يحمي الهاتف والشبكة (لا مسح جماعي متزامن). */
    val maxParallel: Int = 3,
    val perDeviceTimeoutMs: Long = 25_000,
    /** لا يُعاد تعريف جهاز عُرّف حديثاً (منع تكرار الفحص) ما لم يُطلب إجبار. */
    val cooldownMs: Long = 6L * 3_600_000,
    val retryOnceWhenAllSilent: Boolean = true
)

class RunControl {
    private val paused = MutableStateFlow(false)
    fun pause() { paused.value = true }
    fun resume() { paused.value = false }
    val isPaused get() = paused.value
    internal suspend fun awaitResumed() { if (paused.value) paused.first { !it } }
}

data class RunSummary(val total: Int, val identified: Int, val partial: Int, val unknown: Int, val failed: Int, val skipped: Int, val retried: Int, val durationMs: Long)

sealed interface RunEvent {
    data class Started(val total: Int, val toProcess: Int, val skipped: Int) : RunEvent
    data class DeviceStarted(val key: String) : RunEvent
    data class DeviceDone(val key: String, val report: IdentificationReport, val retried: Boolean) : RunEvent
    /** فشل جهاز واحد (مهلة/استثناء) — لا يوقف بقية الأجهزة ولا يُعرض كنجاح. */
    data class DeviceFailed(val key: String, val reason: String) : RunEvent
    data class Skipped(val key: String, val reason: String) : RunEvent
    data class Rejected(val reason: String) : RunEvent
    data class Finished(val summary: RunSummary, val cancelledEarly: Boolean) : RunEvent
}

/**
 * Discovery Orchestrator (مرحلة التعرف): يدير تعريف مجموعة أجهزة بتوازٍ محدود، مهلة لكل جهاز، عزل الأخطاء، إيقاف/استئناف،
 * منع تكرار تشغيلين متزامنين، تخطي ما عُرّف حديثاً، وإعادة محاولة ذكية واحدة حين صمتت كل المحاولات.
 * الإلغاء: يلغي collect للـ Flow كل المهام؛ المحاولات المقفلة (مقابس blocking) تنتهي بمهلتها (≤ مهلة البروتوكول) ولا تُستأنف.
 */
class DiscoveryOrchestrator(
    private val config: OrchestratorConfig = OrchestratorConfig(),
    private val clock: () -> Long = System::currentTimeMillis,
    /** attempt 0 = المحاولة الأولى، 1 = إعادة (يُستحسن مهلة أطول). */
    private val identify: suspend (MergedDevice, Int) -> IdentificationReport
) {
    private val running = AtomicBoolean(false)

    fun run(devices: List<MergedDevice>, lastIdentifiedAt: Map<String, Long> = emptyMap(), force: Boolean = false, control: RunControl = RunControl()): Flow<RunEvent> = channelFlow {
        if (!running.compareAndSet(false, true)) { send(RunEvent.Rejected("a discovery run is already in progress")); return@channelFlow }
        try {
            val t0 = clock()
            val now = t0
            val (skip, todo) = devices.partition { d -> !force && (lastIdentifiedAt[d.key]?.let { now - it < config.cooldownMs } == true) }
            send(RunEvent.Started(devices.size, todo.size, skip.size))
            skip.forEach { send(RunEvent.Skipped(it.key, "identified recently")) }
            val sem = Semaphore(config.maxParallel.coerceAtLeast(1))
            var identified = 0; var partial = 0; var unknown = 0; var failed = 0; var retried = 0
            val lock = Any()
            val jobs = todo.map { d ->
                launch {
                    control.awaitResumed()
                    sem.withPermit {
                        control.awaitResumed()
                        send(RunEvent.DeviceStarted(d.key))
                        var r = attempt(d, 0)
                        var didRetry = false
                        if (r != null && config.retryOnceWhenAllSilent && allSilent(r)) { didRetry = true; attempt(d, 1)?.let { r = it } }
                        val rep = r
                        if (rep == null) { synchronized(lock) { failed++ }; send(RunEvent.DeviceFailed(d.key, lastFailure[d.key] ?: "timeout")) }
                        else {
                            synchronized(lock) {
                                if (didRetry) retried++
                                val k = rep.assessment
                                when {
                                    k.kind.level.rank >= Level.MEDIUM.rank && k.model.level.rank >= Level.MEDIUM.rank -> identified++
                                    k.vendor.level.rank >= Level.MEDIUM.rank || k.kind.level.rank >= Level.MEDIUM.rank -> partial++
                                    else -> unknown++
                                }
                            }
                            send(RunEvent.DeviceDone(d.key, rep, didRetry))
                        }
                    }
                }
            }
            jobs.forEach { it.join() }
            send(RunEvent.Finished(RunSummary(devices.size, identified, partial, unknown, failed, skip.size, retried, clock() - t0), cancelledEarly = false))
        } finally { running.set(false) }
    }

    private val lastFailure = java.util.concurrent.ConcurrentHashMap<String, String>()

    private suspend fun attempt(d: MergedDevice, n: Int): IdentificationReport? = try {
        withTimeoutOrNull(config.perDeviceTimeoutMs) { identify(d, n) }.also { if (it == null) lastFailure[d.key] = "timeout after ${config.perDeviceTimeoutMs} ms" }
    } catch (e: kotlinx.coroutines.CancellationException) { throw e }
    catch (e: Exception) { lastFailure[d.key] = e.javaClass.simpleName + (e.message?.let { ": $it" } ?: ""); null }

    /** كل المحاولات الفعلية (غير المتخطّاة) انتهت بمهلة أو رفض اتصال ولم يُستخرج أي دليل جديد ⇒ تستحق إعادة واحدة. */
    private fun allSilent(r: IdentificationReport): Boolean {
        val tried = r.probes.filter { it.outcome != Outcome.SKIPPED }
        return tried.isNotEmpty() && tried.all { it.outcome == Outcome.TIMEOUT } && r.assessment.kind.value == null
    }
}
