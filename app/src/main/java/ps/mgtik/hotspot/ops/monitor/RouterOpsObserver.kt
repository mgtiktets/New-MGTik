package ps.mgtik.hotspot.ops.monitor

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import ps.mgtik.hotspot.core.network.RouterCallInfo
import ps.mgtik.hotspot.core.network.RouterCallObserver
import ps.mgtik.hotspot.core.network.RouterCallOutcome
import ps.mgtik.hotspot.core.network.RouterCallResult
import ps.mgtik.hotspot.core.network.RouterExecuteResult
import ps.mgtik.hotspot.ops.core.OpsRecorder
import javax.inject.Inject
import javax.inject.Singleton

/**
 * مراقب طلبات الراوتر: يحوّل كل طلب إلى حدث غير حاجب عبر [OpsRecorder]، ويتتبّع الجاري منها في الذاكرة.
 * لا يرمي (المدير يحرس استدعاءاته أيضاً)، ولا يعيد محاولة شيء، ولا يفتح أي اتصال.
 */
@Singleton
class RouterOpsObserver @Inject constructor(private val recorder: OpsRecorder) : RouterCallObserver {

    private val sampler = RequestSampler()
    private val tracker = InFlightTracker()
    private val _pending = MutableStateFlow<List<PendingCall>>(emptyList())
    /** الطلبات الجارية الآن (للواجهة: المعلّق = جارٍ أطول من [MonitorThresholds.STALLED_MS]). */
    val pending: StateFlow<List<PendingCall>> = _pending.asStateFlow()

    private fun now() = System.currentTimeMillis()

    override fun callStarted(info: RouterCallInfo): Long {
        val (corr, _, _) = RouterCallMapper.correlation(info.context, info.executeId)
        val c = tracker.start("${RouterCallMapper.OP_PREFIX}${info.method} ${info.path}", "${info.host}:${info.port}", corr, info.startedAtMs)
        _pending.value = tracker.snapshot()
        return c.token
    }

    override fun callFinished(token: Long, info: RouterCallInfo, result: RouterCallResult) {
        tracker.finish(token)
        _pending.value = tracker.snapshot()
        val t = now()
        val quiet = RouterCallMapper.quiet(info.bypassGate, info.opKind)
        val d = if (result.outcome == RouterCallOutcome.SUCCESS) sampler.successDecision(RouterCallMapper.samplerKey(info), quiet, t)
        else sampler.failureDecision(RouterCallMapper.samplerKey(info, result.error?.code ?: result.outcome.name), quiet, t)
        if (d.suppressedSummary > 0) recorder.record(RouterCallMapper.rateLimitSummary(d.suppressedSummary, t))
        // الإلغاء (مثلاً مهلة كلية فوقه) يُسجَّل دائماً بلا تقييد: نادر ومفيد لتتبع المعلّق
        if (d.record || result.outcome == RouterCallOutcome.CANCELLED) recorder.record(RouterCallMapper.callEvent(info, result, d.repeats))
    }

    override fun executeFinished(result: RouterExecuteResult) {
        // يُستشار المحدِّد فقط لما يستحق حدثاً فعلاً (فشل قبل أي طلب أو مهلة كلية)؛ ما سُجّل على مستوى الطلب يُتجاهل هنا
        val base = RouterCallMapper.executeEvent(result) ?: return
        if (result.cancelled) { recorder.record(base); return }
        val t = now()
        val quiet = RouterCallMapper.quiet(result.bypassGate, result.opKind)
        val d = sampler.failureDecision("execute|${result.error?.code}", quiet, t)
        if (d.suppressedSummary > 0) recorder.record(RouterCallMapper.rateLimitSummary(d.suppressedSummary, t))
        if (d.record) recorder.record(if (d.repeats > 1) base.copy(attempts = d.repeats) else base)
    }
}
