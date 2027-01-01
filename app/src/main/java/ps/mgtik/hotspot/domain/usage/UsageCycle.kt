package ps.mgtik.hotspot.domain.usage

/** حالة المحرك المحفوظة: علامة آخر جمع مُطبَّق (تمنع تطبيق الفترة مرتين) وإزاحة الراوتر وتكلفة آخر قراءة. */
data class UsageState(
    val lastCollectionMs: Long,
    val offsetSeconds: Long,
    val lastReadMs: Long,
    val lastSessionRows: Int
)

/** مخزن المحرك (Room في التطبيق، ذاكرة في الاختبار). [apply] ذرّية: إما كل شيء أو لا شيء. */
interface UsageStore {
    suspend fun checkpoints(): Map<String, Checkpoint>
    suspend fun state(): UsageState?
    suspend fun apply(
        checkpoints: List<Checkpoint>,
        increments: List<BucketIncrement>,
        state: UsageState,
        hourCutoffEpochSec: Long,
        dayCutoff: Long,
        checkpointCutoffMs: Long
    )
}

sealed interface UsageCycleOutcome {
    /** عينة قديمة/مكررة (≤ آخر جمع مُطبَّق): لا تُطبَّق ثانية. */
    data object StaleSample : UsageCycleOutcome

    data class Applied(
        val delta: UsageDelta,
        val firstEver: Boolean,
        val gap: Boolean,
        val baselines: Int,
        val resets: Int
    ) : UsageCycleOutcome
}

/**
 * UsageCycle - دورة جمع واحدة كاملة بمنطق نقي فوق [UsageStore]: قراءة الحالة، حساب الفروق، توزيعها على الساعات والأيام،
 * ثم كتابة ذرّية. إعادة معالجة العينة نفسها تُرفض ([UsageCycleOutcome.StaleSample]) فالقيمة لا تتضاعف أبداً.
 * أول جمع يضع نقاط أساس فقط (لا فترة سابقة). الجمع بعد فجوة أطول من [UsageCollectionPolicy.MAX_GAP_MS] يُعلَّم ناقصاً.
 */
object UsageCycle {
    suspend fun run(
        store: UsageStore,
        readings: List<SessionReading>,
        sampleMs: Long,
        /** إزاحة الراوتر المحسوبة من ساعته (null إن لم تُقرأ): تُفضَّل، ثم آخر إزاحة محفوظة، ثم إزاحة الجهاز. */
        routerOffsetSeconds: Long?,
        deviceOffsetSeconds: Long,
        readDurationMs: Long
    ): UsageCycleOutcome {
        val state = store.state()
        if (state != null && sampleMs <= state.lastCollectionMs) return UsageCycleOutcome.StaleSample

        val offset = routerOffsetSeconds ?: state?.offsetSeconds ?: deviceOffsetSeconds
        val previous = state?.lastCollectionMs
        val result = UsageDeltaEngine.process(store.checkpoints(), readings, sampleMs, previous)

        val gap = previous != null && UsageCollectionPolicy.isGap(previous, sampleMs)
        val increments = if (previous == null) emptyList()
        else UsageBucketing.distribute(previous, sampleMs, result.delta, offset, gap)

        store.apply(
            checkpoints = result.checkpoints,
            increments = increments,
            state = UsageState(sampleMs, offset, readDurationMs, readings.size),
            hourCutoffEpochSec = UsageRetention.hourlyCutoffEpochSec(sampleMs, offset),
            dayCutoff = UsageRetention.dailyCutoffDay(sampleMs, offset),
            checkpointCutoffMs = UsageRetention.checkpointCutoffMs(sampleMs)
        )
        return UsageCycleOutcome.Applied(result.delta, previous == null, gap, result.baselines, result.resets)
    }
}
