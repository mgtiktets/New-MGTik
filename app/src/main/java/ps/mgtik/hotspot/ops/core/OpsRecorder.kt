package ps.mgtik.hotspot.ops.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ClosedReceiveChannelException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import ps.mgtik.hotspot.ops.diagnostics.IssueFingerprint
import java.util.concurrent.atomic.AtomicLong

data class OpsRecorderStats(val written: Long = 0, val dropped: Long = 0, val failures: Long = 0, val lastError: String? = null)

/**
 * مسجّل الأحداث التشغيلية. قواعده:
 *  - [record] لا يحجب ولا يرمي أبداً: يضع الحدث في قناة محدودة (عند الامتلاء يُسقط الأقدم ويُعدّ في [OpsRecorderStats.dropped]).
 *  - كاتب خلفي واحد يجمّع دفعات ويكتبها؛ فشل الكتابة يُحصى ولا يُنتج Crash ولا يوقف التسجيل.
 *  - التنقية والاقتطاع يجريان على خيط الكاتب لا على خيط المستدعي.
 *  - لا تحديث للأحداث بعد كتابتها؛ التنظيف بسياسة الاحتفاظ فقط ([OpsEventSink.prune]) وبحد زمني بين مرتين.
 */
class OpsRecorder(
    private val sink: OpsEventSink,
    scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
    private val policy: OpsRetentionPolicy = OpsRetentionPolicy(),
    private val pruneIntervalMs: Long = 10 * 60 * 1000L,
    capacity: Int = OpsLimits.QUEUE_CAPACITY,
    private val batchMax: Int = OpsLimits.BATCH_MAX
) {
    private sealed interface Item {
        class Ev(val event: OpsEvent) : Item
        class Flush(val done: CompletableDeferred<Unit>) : Item
    }

    private val written = AtomicLong()
    private val dropped = AtomicLong()
    private val failures = AtomicLong()
    @Volatile private var lastError: String? = null
    @Volatile private var lastPruneMs = 0L
    private val _stats = MutableStateFlow(OpsRecorderStats())
    val stats: StateFlow<OpsRecorderStats> = _stats.asStateFlow()

    // قناة بسعة محدودة بسياسة SUSPEND مع trySend: الإخلاء اليدوي أدناه يجعل عدّ المُسقَط دقيقاً
    // (onUndeliveredElement لا تُستدعى مع DROP_OLDEST في كل إصدارات المكتبة، فلا يُعتمد عليها).
    private val channel = Channel<Item>(capacity)
    /** تسلسل المنتجين حتى لا يزيح record حاجز flush أثناء إدراجه. */
    private val enqueueLock = Any()

    private fun evicted(item: Item) {
        when (item) {
            is Item.Ev -> { dropped.incrementAndGet(); publish() }
            is Item.Flush -> item.done.complete(Unit)
        }
    }

    init { scope.launch { writerLoop() } }

    /** تسجيل غير حاجب. آمن من أي خيط ولا يرمي. */
    fun record(event: OpsEvent) {
        try {
            OpsBreadcrumbs.add(event)
            val item = Item.Ev(event)
            synchronized(enqueueLock) {
                if (channel.trySend(item).isSuccess) return
                // ممتلئة: نسقط أقدم حدث فقط. حاجز flush ليس حدثاً ولا يجوز تجاوزه أو إكماله مبكراً.
                when (val oldest = channel.tryReceive().getOrNull()) {
                    is Item.Ev -> {
                        evicted(oldest)
                        if (!channel.trySend(item).isSuccess) { dropped.incrementAndGet(); publish() }
                    }
                    is Item.Flush -> {
                        // أعد الحاجز إلى القناة واترك الحدث الجديد يُسقط؛ سلامة flush أهم من حدث إضافي.
                        channel.trySend(oldest)
                        dropped.incrementAndGet()
                        publish()
                    }
                    null -> if (!channel.trySend(item).isSuccess) { dropped.incrementAndGet(); publish() }
                }
            }
        } catch (_: Throwable) { dropped.incrementAndGet() }
    }

    /** ينتظر كتابة كل ما سُجّل قبل الاستدعاء (للاختبارات وقبل التصدير). */
    suspend fun flush() {
        val done = CompletableDeferred<Unit>()
        // إذا امتلأت القناة ننتظر مساحة بدلاً من الرجوع وكأن كل الأحداث السابقة كُتبت.
        while (true) {
            val accepted = synchronized(enqueueLock) { channel.trySend(Item.Flush(done)).isSuccess }
            if (accepted) break
            yield()
        }
        done.await()
    }

    /** تنظيف فوري بالسياسة (عند بدء التطبيق مثلاً). لا يرمي. */
    suspend fun pruneNow(): Int = try {
        lastPruneMs = clock()
        sink.prune(policy, lastPruneMs)
    } catch (e: CancellationException) { throw e } catch (e: Throwable) { noteFailure(e); 0 }

    private suspend fun writerLoop() {
        val batch = ArrayList<OpsEvent>(batchMax)
        val flushes = ArrayList<CompletableDeferred<Unit>>()
        while (true) {
            val first = try { channel.receive() } catch (_: ClosedReceiveChannelException) { return }
            var item: Item? = first
            while (item != null) {
                when (item) {
                    is Item.Ev -> batch += item.event
                    is Item.Flush -> flushes += item.done
                }
                item = if (batch.size >= batchMax) null else channel.tryReceive().getOrNull()
            }
            writeBatch(batch)
            batch.clear()
            // flush() is a completion barrier for both persisted events and due retention work.
            maybePrune()
            flushes.forEach { it.complete(Unit) }
            flushes.clear()
        }
    }

    private suspend fun writeBatch(batch: List<OpsEvent>) {
        if (batch.isEmpty()) return
        val safe = ArrayList<OpsEvent>(batch.size)
        for (e in batch) {
            try { safe += OpsRedactor.sanitize(e).let { it.copy(fingerprint = IssueFingerprint.of(it)) } } catch (t: Throwable) { noteFailure(t) } // حدث واحد معطوب لا يُسقط الدفعة
        }
        if (safe.isEmpty()) return
        try {
            sink.insert(safe)
            written.addAndGet(safe.size.toLong())
            publish()
        } catch (e: CancellationException) { throw e } catch (t: Throwable) { noteFailure(t) }
    }

    private suspend fun maybePrune() {
        if (clock() - lastPruneMs < pruneIntervalMs) return
        pruneNow()
    }

    private fun noteFailure(t: Throwable) {
        failures.incrementAndGet()
        lastError = "${t.javaClass.simpleName}: ${t.message?.take(200)}"
        publish()
    }

    private fun publish() { _stats.value = OpsRecorderStats(written.get(), dropped.get(), failures.get(), lastError) }
}
