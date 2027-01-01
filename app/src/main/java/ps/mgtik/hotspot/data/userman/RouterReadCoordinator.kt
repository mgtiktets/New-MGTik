package ps.mgtik.hotspot.data.userman

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import ps.mgtik.hotspot.core.network.PageMode
import ps.mgtik.hotspot.core.network.PageWindow
import ps.mgtik.hotspot.core.result.ApiError
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.core.result.RetryPolicy
import ps.mgtik.hotspot.core.result.map
import javax.inject.Inject
import javax.inject.Singleton

/** نتيجة قراءة من المنسّق: [fromCache] = أُعيد استعمال نتيجة حديثة ولم يُرسَل طلب جديد للراوتر. */
data class Snapshot<T>(val data: T, val readAtMillis: Long, val fromCache: Boolean, val version: Long = 0L)

/**
 * أولوية القراءة، وهي سياسة جدولة فعلية ([RouterReadCoordinator]) لا وسماً تعريفياً:
 *
 * - USER_ACTION (طلب أدخله المستخدم) ثم VISIBLE (شاشة مفتوحة) تُخدَمان قبل BACKGROUND (تحديث خلفي) دائماً.
 * - القراءات الخلفية لا تشغل إلا جزءاً من الممرات المتزامنة (يبقى ممر واحد على الأقل للمقدّمة)، وطابورها محدود،
 *   وانتظارها محدود بزمن، وتُلغى حين يغادرها كل منتظريها.
 * - قراءة خلفية انتظرت طويلاً تُرقّى إلى VISIBLE (لا تجويع).
 */
enum class ReadPriority { USER_ACTION, VISIBLE, BACKGROUND }

/** معلومات إدارة الكاش لمفتاح واحد (للتشخيص والعرض): العمر ومدى الحداثة ورقم الإصدار الذي يتغير مع كل قراءة ناجحة. */
data class CacheInfo(val readAtMillis: Long, val ageMillis: Long, val fresh: Boolean, val version: Long, val hits: Long)

/**
 * عدّادات كل نوع مورد (الجزء بعد هوية الراوتر في المفتاح، مثل live وuser): أساس قياس قبل أي تحسين.
 * لا تحمل أي بيانات اعتماد ولا أسماء مستخدمين ولا عناوين: أنواع الموارد وأرقام فقط.
 *
 * - [fetches] = رحلات جلب بدأت، [joined] = قراء انضموا لرحلة جارية (دُمجوا بـ SingleFlight)، [hits] = إصابات كاش.
 * - [retries] = محاولات إضافية بعد فشل قابل للإعادة، [fetchMsTotal]/[fetchMsMax] زمن التنفيذ على الراوتر (بلا انتظار الدور).
 * - [lastRows] = عدد عناصر آخر نتيجة ناجحة (حجم الدفعة)، [rejected] = طلبات رُفضت من الجدولة (طابور ممتلئ/انتهى انتظارها).
 */
data class ReadStats(
    val hits: Long = 0,
    val fetches: Long = 0,
    val joined: Long = 0,
    val errors: Long = 0,
    val cancelled: Long = 0,
    val retries: Long = 0,
    val fetchMsTotal: Long = 0,
    val fetchMsMax: Long = 0,
    val lastRows: Int = 0,
    val rejected: Long = 0
) {
    val avgFetchMs: Long get() = if (fetches == 0L) 0L else fetchMsTotal / fetches
}

/** لقطة تشخيص عامة للمنسّق (للتطوير): تجميع حسب نوع المورد + حالة الطابور والكاش. */
data class ReadDiagnostics(
    val perResource: Map<String, ReadStats>,
    val queued: Int,
    val running: Int,
    val peakQueued: Int,
    val cacheEntries: Int,
    val evicted: Long,
    val sweeps: Long
) {
    val pending: Int get() = queued + running
}

/** إعدادات الجدولة والكاش (قيم افتراضية للإنتاج؛ الاختبارات تصغّرها). */
data class ReadSchedulerConfig(
    /** أقصى عدد قراءات تعمل معاً عبر المنسّق (الاتصال واحد؛ هذا سقف على ما يُرسل له). */
    val maxConcurrent: Int = 2,
    /** أقصى عدد قراءات خلفية تعمل معاً؛ الباقي محجوز للمقدّمة. */
    val maxBackgroundRunning: Int = 1,
    /** أقصى عدد قراءات خلفية منتظرة؛ ما زاد يُرفض فوراً. */
    val backgroundQueueCap: Int = 4,
    /** أقصى انتظار لقراءة خلفية قبل التخلي عنها. */
    val backgroundMaxWaitMs: Long = 10_000L,
    /** بعد هذه المدة في الطابور تُرقّى قراءة خلفية إلى VISIBLE. */
    val agingMs: Long = 20_000L,
    /** سقف عدد مفاتيح الكاش (الأقدم استعمالاً يُخلى أولاً). */
    val maxEntries: Int = 256,
    val sweepIntervalMs: Long = 30_000L,
    /** أقصى عمر لقطة يُستكمل عليها الترقيم بعد صفحتها الأولى. */
    val pageSnapshotMaxAgeMs: Long = 120_000L,
    /** أساس التراجع الأُسّي بين محاولات القراءة. */
    val retryBaseMs: Long = 500L,
    /** محاولات القراءات الأمامية (1 = بلا إعادة). الخلفية لا تُعاد: حلقة استطلاعها لها تراجعها الخاص. */
    val foregroundAttempts: Int = 2,
    val backgroundAttempts: Int = 1
)

/** رموز أخطاء الجدولة والترقيم (قابلة لإعادة المحاولة). */
object ReadErrors {
    const val QUEUE_FULL = "ERR_READ_QUEUE_FULL"
    const val SCHEDULE_TIMEOUT = "ERR_READ_SCHEDULE_TIMEOUT"
    const val PAGE_CURSOR_EXPIRED = "ERR_READ_PAGE_CURSOR_EXPIRED"
}

/** مؤشر استكمال صفحات لقطة محلية: يربط الصفحة التالية بإصدار اللقطة التي قُطعت منها. */
data class PageToken(val snapshotVersion: Long, val offset: Int)

/**
 * صفحة من لقطة محلية. [mode] دائماً [PageMode.LOCAL_WINDOW]: اللقطة كلها نُزِّلت من الراوتر مرة واحدة (لأن RouterOS لا يوفّر
 * offset ولا cursor)، والصفحات تُقتطع منها في الذاكرة بلا طلب جديد. [total] = حجم اللقطة كاملة.
 */
data class ReadPage<T>(
    val items: List<T>,
    val next: PageToken?,
    val total: Int,
    val snapshotVersion: Long,
    val readAtMillis: Long,
    val fromCache: Boolean,
    val mode: PageMode = PageMode.LOCAL_WINDOW
) {
    val hasMore: Boolean get() = next != null
}

/**
 * RouterReadCoordinator - نقطة واحدة لقراءات الراوتر المشتركة: يدمج الطلبات المتطابقة الجارية (SingleFlight)،
 * ويعيد استعمال النتيجة الحديثة (TTL حسب [ReadPolicy])، ويُبطل بعد أي كتابة، ويجدول القراءات بأولوياتها.
 *
 * - المفتاح يحمل هوية الراوتر، فلا تختلط نتائج راوترين.
 * - القراءة الجارية تعيش في نطاق المنسّق لا في كوروتين المستدعي: إلغاء شاشة لا يقتل قراءة بدأت وينتظرها غيرها.
 *   لكن قراءة لم تبدأ بعد (ما زالت في الطابور) أو خلفية يُلغيها خروج آخر منتظر، فلا تُشغل الراوتر بلا مستفيد.
 * - الإبطال يرفع «جيل» المفتاح: قراءة بدأت قبل الإبطال تُحفَظ لكنها تُعدّ قديمة فلا تُقدَّم على أنها حديثة.
 * - الفشل لا يمسح آخر نتيجة ناجحة ([peek]).
 * - الجدولة: ممرات محدودة ([ReadSchedulerConfig.maxConcurrent])؛ المقدّمة قبل الخلفية؛ الخلفية بسقف وانتظار محدودين.
 * - إعادة المحاولة محدودة وللأخطاء القابلة للإعادة فقط ([RetryPolicy.reads]) داخل رحلة الجلب نفسها، فيشاركها كل المنتظرين.
 * - الكاش للذاكرة فقط؛ المدخلات الخاملة تُخلى بعد [ReadPolicy.retainMs] وبسقف عدد ([sweep]).
 * - كل التعديلات على الجداول تحت `synchronized` قصير (لا تعليق داخله).
 *
 * قيد: لا تستدعِ [read] من داخل دالة `fetch` لقراءة أخرى؛ الرحلة تشغل ممراً، والتداخل قد يستهلك الممرات كلها.
 * التركيب يتم عند المستدعي (انظر [UserManSource.usageOverviewSnapshot]).
 */
@Singleton
class RouterReadCoordinator internal constructor(
    private val scope: CoroutineScope,
    private val cfg: ReadSchedulerConfig = ReadSchedulerConfig(),
    private val now: () -> Long
) {
    @Inject constructor() : this(CoroutineScope(SupervisorJob() + Dispatchers.Default), ReadSchedulerConfig(), System::currentTimeMillis)

    private class Waiter(val entry: Entry, val token: Long, var priority: ReadPriority, val enqueuedAt: Long) {
        val signal = CompletableDeferred<Unit>()
        var granted = false
        /** حُسب ممراً خلفياً عند المنح (بعد الترقية لا يُحسب). */
        var countedBackground = false
    }

    private class Entry {
        var value: Any? = null
        var readAt = 0L
        /** false بعد الإبطال أو لقراءة بدأت قبله: القيمة تبقى للعرض القديم (peek) ولا تُقدَّم حديثة. */
        var fresh = false
        var epoch = 0L
        var flight: Deferred<AppResult<Snapshot<Any>>>? = null
        /** يتغير مع كل رحلة جلب: رحلة ملغاة أو قديمة لا تمسّ حالة رحلة أحدث. */
        var flightToken = 0L
        var waiters = 0
        var priority = ReadPriority.VISIBLE
        var version = 0L
        var hits = 0L
        /** وسوم التبعية المعلنة في آخر قراءة؛ فارغة = غير معلنة فتُبطلها أي كتابة. */
        var tags: Set<ReadTag> = emptySet()
        /** آخر استعمال (للإخلاء). */
        var lastAccess = 0L
        /** نالت الرحلة ممراً وبدأت تنفيذ الجلب فعلاً. */
        var started = false
        /** مكانها في الطابور قبل المنح (للترقية عند انضمام قارئ أعلى أولوية). */
        var ticket: Waiter? = null
    }

    private class SlotUnavailable(val error: ApiError) : Exception()

    private val lock = Any()
    private val entries = HashMap<String, Entry>()
    private val stats = HashMap<String, ReadStats>()

    // الجدولة (كلها تحت lock)
    private val queue = ArrayList<Waiter>()
    private var running = 0
    private var runningBackground = 0
    private var peakQueued = 0
    private var evicted = 0L
    private var sweeps = 0L
    private var lastSweep = 0L

    /** نوع المورد = ما بعد أول «|» (هوية الراوتر قبلها) حتى «|» التالية؛ بدونها يكون المفتاح كله. */
    private fun resourceOf(key: String): String {
        val i = key.indexOf('|')
        if (i < 0) return key
        val rest = key.substring(i + 1)
        val j = rest.indexOf('|')
        return if (j < 0) rest else rest.substring(0, j)
    }
    private fun bump(key: String, f: (ReadStats) -> ReadStats) { val r = resourceOf(key); stats[r] = f(stats[r] ?: ReadStats()) }

    // ───── الجدولة ─────

    private fun effective(w: Waiter, t: Long): ReadPriority =
        if (w.priority == ReadPriority.BACKGROUND && t - w.enqueuedAt >= cfg.agingMs) ReadPriority.VISIBLE else w.priority

    /** يمنح الممرات الفارغة لأفضل المنتظرين: الأعلى أولوية ثم الأقدم؛ الخلفية لا تتجاوز سقفها. يُستدعى تحت lock. */
    private fun dispatchLocked() {
        while (running < cfg.maxConcurrent && queue.isNotEmpty()) {
            val t = now()
            var best: Waiter? = null
            var bestPri = ReadPriority.BACKGROUND
            for (w in queue) {
                val p = effective(w, t)
                if (p == ReadPriority.BACKGROUND && runningBackground >= cfg.maxBackgroundRunning) continue
                if (best == null || p < bestPri) { best = w; bestPri = p }   // الطابور بترتيب الوصول: الأول عند التعادل هو الأقدم
            }
            val w = best ?: return
            queue.remove(w)
            w.granted = true
            w.countedBackground = bestPri == ReadPriority.BACKGROUND
            running++
            if (w.countedBackground) runningBackground++
            if (w.entry.flightToken == w.token) { w.entry.started = true; w.entry.ticket = null }
            w.signal.complete(Unit)
        }
    }

    private fun releaseLocked(w: Waiter) {
        running--
        if (w.countedBackground) runningBackground--
        dispatchLocked()
    }

    /** ينتظر ممراً حسب الأولوية، ينفّذ [block] به، ويحرره دائماً. [block] يتلقى أولوية المنح الفعلية. */
    private suspend fun <R> withSlot(key: String, entry: Entry, token: Long, block: suspend (ReadPriority) -> R): R {
        val w: Waiter
        synchronized(lock) {
            val pri = entry.priority
            if (pri == ReadPriority.BACKGROUND && queue.count { it.priority == ReadPriority.BACKGROUND } >= cfg.backgroundQueueCap) {
                bump(key) { it.copy(rejected = it.rejected + 1) }
                throw SlotUnavailable(ApiError(ReadErrors.QUEUE_FULL, "Too many pending background reads", retryable = true))
            }
            w = Waiter(entry, token, pri, now())
            entry.ticket = w
            queue += w
            if (queue.size > peakQueued) peakQueued = queue.size
            dispatchLocked()
        }
        try {
            if (w.priority == ReadPriority.BACKGROUND) withTimeout(cfg.backgroundMaxWaitMs) { w.signal.await() } else w.signal.await()
        } catch (t: Throwable) {
            synchronized(lock) {
                if (w.granted) releaseLocked(w) else { queue.remove(w); if (entry.ticket === w) entry.ticket = null }
            }
            if (t is TimeoutCancellationException) {
                synchronized(lock) { bump(key) { it.copy(rejected = it.rejected + 1) } }
                throw SlotUnavailable(ApiError(ReadErrors.SCHEDULE_TIMEOUT, "Background read waited too long for a slot", retryable = true))
            }
            throw t
        }
        val granted = synchronized(lock) { w.priority }
        try {
            return block(granted)
        } finally {
            synchronized(lock) { releaseLocked(w) }
        }
    }

    // ───── القراءة ─────

    @Suppress("UNCHECKED_CAST")
    suspend fun <T : Any> read(
        key: String,
        maxAgeMs: Long,
        force: Boolean = false,
        priority: ReadPriority = ReadPriority.VISIBLE,
        tags: Set<ReadTag> = emptySet(),
        sizeOf: ((T) -> Int)? = null,
        fetch: suspend () -> AppResult<T>
    ): AppResult<Snapshot<T>> {
        var created: Deferred<AppResult<Snapshot<Any>>>? = null
        val entry: Entry
        val flight: Deferred<AppResult<Snapshot<Any>>>
        synchronized(lock) {
            val t0 = now()
            if (t0 - lastSweep >= cfg.sweepIntervalMs) sweepLocked(t0)
            val e = entries.getOrPut(key) { Entry() }
            e.tags = tags
            e.lastAccess = t0
            val v = e.value
            if (!force && v != null && e.fresh && t0 - e.readAt < maxAgeMs) {
                e.hits++
                bump(key) { it.copy(hits = it.hits + 1) }
                return AppResult.Success(Snapshot(v as T, e.readAt, fromCache = true, version = e.version))
            }
            entry = e
            val inFlight = e.flight
            if (inFlight != null) {
                bump(key) { it.copy(joined = it.joined + 1) }
                // قارئ أعلى أولوية ينضم لقراءة جارية أو منتظرة: تصبح بأولويته (فلا تُلغى من تحته ولا تنتظر خلف الخلفية)
                if (priority < e.priority) {
                    e.priority = priority
                    e.ticket?.let { w -> if (priority < w.priority) { w.priority = priority; dispatchLocked() } }
                }
                flight = inFlight
            } else {
                val startEpoch = e.epoch
                val token = ++e.flightToken
                e.priority = priority
                e.started = false
                e.ticket = null
                bump(key) { it.copy(fetches = it.fetches + 1) }
                val d = scope.async(start = CoroutineStart.LAZY) { runFetch(key, startEpoch, token, sizeOf, fetch) }
                e.flight = d
                created = d
                flight = d
            }
            e.waiters++
        }
        // يبدأ بعد تحرير القفل (لا تنفيذ متداخل داخل synchronized)
        created?.start()
        try {
            return flight.await() as AppResult<Snapshot<T>>
        } finally {
            var cancel = false
            synchronized(lock) {
                entry.waiters--
                // آخر منتظر غادر: قراءة خلفية لم تنتهِ، أو أي قراءة لم تبدأ بعد (في الطابور)، تُلغى ولا تُشغل الراوتر بلا مستفيد.
                // قراءة بدأت فعلاً وليست خلفية تكتمل وتُحفظ لمن يطلبها بعدهم.
                if (entry.waiters == 0 && entry.flight === flight && flight.isActive &&
                    (entry.priority == ReadPriority.BACKGROUND || !entry.started)
                ) {
                    entry.flight = null
                    entry.flightToken++
                    entry.ticket = null
                    bump(key) { it.copy(cancelled = it.cancelled + 1) }
                    cancel = true
                }
            }
            if (cancel) flight.cancel()
        }
    }

    private suspend fun <T : Any> runFetch(
        key: String,
        startEpoch: Long,
        token: Long,
        sizeOf: ((T) -> Int)?,
        fetch: suspend () -> AppResult<T>
    ): AppResult<Snapshot<Any>> {
        val entry = synchronized(lock) { entries[key]?.takeIf { it.flightToken == token } }
            ?: return AppResult.Error(ApiError(ReadErrors.SCHEDULE_TIMEOUT, "Read was cancelled before it started", retryable = true))
        var startedAt = 0L
        var extraAttempts = 0
        val r: AppResult<T> = try {
            withSlot(key, entry, token) { grantedPriority ->
                startedAt = now()
                val attempts = if (grantedPriority == ReadPriority.BACKGROUND) cfg.backgroundAttempts else cfg.foregroundAttempts
                var calls = 0
                val res = RetryPolicy.reads(
                    maxAttempts = attempts.coerceAtLeast(1),
                    baseMs = cfg.retryBaseMs,
                    // انتهاء مهلة والاتصال حي = راوتر بطيء؛ إعادة الطلب تضاعف الانتظار وتزيد الحمل، فلا إعادة
                    shouldRetry = { it.code != ApiError.CODE_OPERATION_TIMEOUT && it.code != ApiError.CODE_TIMEOUT }
                ) {
                    calls++
                    try {
                        fetch()
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (e: Exception) {
                        AppResult.Error(ApiError.mapThrowable(e))
                    }
                }
                extraAttempts = calls - 1
                res
            }
        } catch (ce: CancellationException) {
            withContext(NonCancellable) { synchronized(lock) { entries[key]?.takeIf { it.flightToken == token }?.flight = null } }
            throw ce
        } catch (s: SlotUnavailable) {
            synchronized(lock) { entries[key]?.takeIf { it.flightToken == token }?.let { it.flight = null; it.ticket = null } }
            AppResult.Error(s.error)
        } catch (e: Exception) {
            AppResult.Error(ApiError.mapThrowable(e))
        }
        val tookMs = if (startedAt == 0L) 0L else (now() - startedAt).coerceAtLeast(0L)
        val rows = (r as? AppResult.Success<T>)?.let { s -> sizeOf?.invoke(s.data) }
        var version = 0L
        synchronized(lock) {
            if (startedAt != 0L) {
                bump(key) {
                    it.copy(
                        retries = it.retries + extraAttempts,
                        fetchMsTotal = it.fetchMsTotal + tookMs,
                        fetchMsMax = maxOf(it.fetchMsMax, tookMs),
                        lastRows = rows ?: it.lastRows
                    )
                }
            }
            val en = entries[key]
            // رحلة أُلغيت أو حلّت محلها رحلة أحدث (أو أُخلي مدخلها): لا تكتب شيئاً
            if (en != null && en.flightToken == token) {
                en.flight = null
                if (r is AppResult.Success) {
                    en.value = r.data
                    en.readAt = now()
                    en.fresh = en.epoch == startEpoch
                    version = ++en.version
                } else if (r is AppResult.Error) {
                    bump(key) { it.copy(errors = it.errors + 1) }
                }
            }
        }
        return r.map { Snapshot<Any>(it, now(), fromCache = false, version = version) }
    }

    // ───── الترقيم المحلي ─────

    /**
     * قراءة مرقَّمة من **لقطة محلية** (ليست ترقيماً من الراوتر: RouterOS لا يوفّر offset/cursor، فاللقطة تُنزَّل كاملة مرة واحدة).
     *
     * - الصفحة الأولى ([token] = null): تمرّ عبر [read] (SingleFlight + TTL + أولوية + إعادة محاولة)، فاستدعاءات متتابعة
     *   متزامنة تتشارك جلباً واحداً، وتُقتطع الصفحة من اللقطة.
     * - الاستكمال ([token] != null): من اللقطة نفسها في الذاكرة **بلا أي طلب للراوتر**، ما دامت اللقطة لم تُبطَل بكتابة
     *   ولم تتجاوز [ReadSchedulerConfig.pageSnapshotMaxAgeMs] ولم يتغير إصدارها. غير ذلك = [ReadErrors.PAGE_CURSOR_EXPIRED]
     *   (قابل للإعادة): على المستدعي إعادة القراءة من الصفحة الأولى، فلا تُخلط صفحات لقطتين ولا تُعرض بيانات بعد كتابة مؤثرة.
     * - انقطاع الاتصال أثناء الاستكمال لا يؤثر (لا اتصال مطلوب)؛ انقطاعه أثناء الصفحة الأولى يعيد خطأها ويبقى [peek] متاحاً.
     */
    suspend fun <T : Any> readPage(
        key: String,
        maxAgeMs: Long,
        pageSize: Int,
        token: PageToken? = null,
        force: Boolean = false,
        priority: ReadPriority = ReadPriority.VISIBLE,
        tags: Set<ReadTag> = emptySet(),
        fetchAll: suspend () -> AppResult<List<T>>
    ): AppResult<ReadPage<T>> {
        val size = pageSize.coerceIn(1, PageWindow.MAX_PAGE_SIZE)
        if (token != null) {
            @Suppress("UNCHECKED_CAST")
            val cont: Triple<List<T>, Long, Long>? = synchronized(lock) {
                val e = entries[key]
                val v = e?.value
                val t0 = now()
                if (e != null && v != null && e.fresh && e.version == token.snapshotVersion && t0 - e.readAt <= cfg.pageSnapshotMaxAgeMs) {
                    e.lastAccess = t0
                    Triple(v as List<T>, e.readAt, e.version)
                } else null
            }
            return if (cont != null) AppResult.Success(windowOf(cont.first, token.offset, size, cont.second, cont.third, fromCache = true))
            else AppResult.Error(ApiError(ReadErrors.PAGE_CURSOR_EXPIRED, "Page snapshot changed or expired; restart from the first page", retryable = true))
        }
        return read<List<T>>(key, maxAgeMs, force, priority, tags, sizeOf = { it.size }, fetch = fetchAll)
            .map { snap -> windowOf(snap.data, 0, size, snap.readAtMillis, snap.version, snap.fromCache) }
    }

    private fun <T> windowOf(all: List<T>, offset: Int, size: Int, readAt: Long, version: Long, fromCache: Boolean): ReadPage<T> {
        val w = PageWindow.slice(all, offset, size)
        return ReadPage(w.items, w.nextOffset?.let { PageToken(version, it) }, all.size, version, readAt, fromCache)
    }

    // ───── الاطلاع والإبطال والتنظيف ─────

    /** آخر نتيجة ناجحة مخزَّنة (حتى لو قديمة) لعرضها بعلامة Stale عند الفشل؛ null = لا شيء. */
    @Suppress("UNCHECKED_CAST")
    fun <T : Any> peek(key: String): Snapshot<T>? = synchronized(lock) {
        entries[key]?.takeIf { it.value != null }?.let { Snapshot(it.value as T, it.readAt, fromCache = true, version = it.version) }
    }

    /** معلومات الكاش لمفتاح (null = لا شيء مخزَّن). */
    fun info(key: String): CacheInfo? = synchronized(lock) {
        entries[key]?.takeIf { it.value != null }?.let {
            CacheInfo(it.readAt, now() - it.readAt, it.fresh, it.version, it.hits)
        }
    }

    /** عدّادات كل نوع مورد منذ بدء التطبيق (نسخة للقراءة فقط). */
    fun stats(): Map<String, ReadStats> = synchronized(lock) { HashMap(stats) }

    /** لقطة تشخيص للتطوير: عدّادات الموارد + الطابور + حجم الكاش. لا تحمل مفاتيح ولا هوية راوتر. */
    fun diagnostics(): ReadDiagnostics = synchronized(lock) {
        ReadDiagnostics(HashMap(stats), queue.size, running, peakQueued, entries.size, evicted, sweeps)
    }

    /**
     * يؤجّل عملاً إحصائياً حتى تخلو الجدولة (لا قراءة جارية ولا منتظرة)، فلا تزاحم الأعمال الإحصائية ما يراه المستخدم أولاً.
     * خلوّ متتالٍ مرتين (تفصل بينهما [settleMs]) يُعدّ هدوءاً: قراءة تبدأ في الفاصل تُمدّد الانتظار.
     * سقف الانتظار [maxWaitMs] إلزامي فلا يتجوّع العمل المؤجَّل أمام استطلاع متواصل. يعيد true إن سادت الهدوء، false إن انتهى السقف.
     */
    suspend fun awaitQuiet(maxWaitMs: Long = 4_000L, pollMs: Long = 100L, settleMs: Long = 150L): Boolean {
        val deadline = now() + maxWaitMs
        while (true) {
            if (pendingNow() == 0) {
                delay(settleMs)
                if (pendingNow() == 0) return true
            }
            if (now() >= deadline) return false
            delay(pollMs)
        }
    }

    private fun pendingNow(): Int = synchronized(lock) { queue.size + running }

    /** يُبطل مفاتيح محددة (القراءة التالية تذهب للراوتر). */
    fun invalidate(vararg keys: String) = synchronized(lock) {
        keys.forEach { k -> entries[k]?.let { it.epoch++; it.fresh = false } }
    }

    /** يُبطل كل مفاتيح راوتر (بادئة المفتاح) — بعد أي كتابة عليه. */
    fun invalidatePrefix(prefix: String) = synchronized(lock) {
        entries.forEach { (k, e) -> if (k.startsWith(prefix)) { e.epoch++; e.fresh = false } }
    }

    /**
     * يُبطل قراءات راوتر (بادئة المفتاح) التي تتقاطع وسومها مع [tags]، وكل قراءة بلا وسوم معلنة (الأمان).
     * [tags] فارغة = لا شيء تغيّر فلا إبطال.
     */
    fun invalidateTags(prefix: String, tags: Set<ReadTag>) = synchronized(lock) {
        if (tags.isEmpty()) return@synchronized
        entries.forEach { (k, e) ->
            if (k.startsWith(prefix) && (e.tags.isEmpty() || e.tags.any { it in tags })) { e.epoch++; e.fresh = false }
        }
    }

    /**
     * يُخلي المدخلات الخاملة: التي لا رحلة جارية ولا منتظر لها وتجاوزت [ReadPolicy.retainMs] منذ آخر استعمال، ثم الأقدم
     * استعمالاً حتى يعود العدد تحت [ReadSchedulerConfig.maxEntries]. لا يمسّ مدخلاً قيد الاستعمال. يعيد عدد المُخلى.
     */
    fun sweep(): Int = synchronized(lock) { sweepLocked(now()) }

    private fun sweepLocked(t: Long): Int {
        var removed = 0
        val it = entries.entries.iterator()
        while (it.hasNext()) {
            val (k, e) = it.next()
            if (e.flight != null || e.waiters > 0) continue
            if (t - e.lastAccess >= ReadPolicy.retainMs(resourceOf(k))) { it.remove(); removed++ }
        }
        if (entries.size > cfg.maxEntries) {
            val idle = entries.entries.filter { it.value.flight == null && it.value.waiters == 0 }.sortedBy { it.value.lastAccess }
            var over = entries.size - cfg.maxEntries
            for (en in idle) { if (over <= 0) break; entries.remove(en.key); removed++; over-- }
        }
        evicted += removed
        sweeps++
        lastSweep = t
        return removed
    }

    /** تسجيل خروج / تغيير راوتر / إعادة تشغيل الراوتر. */
    fun clear() = synchronized(lock) {
        // قراءات جارية تنتهي وتُحفظ كقديمة (جيل مرفوع)؛ الخاملة تُمحى كلها
        entries.values.forEach { it.epoch++; it.fresh = false; it.value = null }
        val it = entries.entries.iterator()
        while (it.hasNext()) { val e = it.next().value; if (e.flight == null && e.waiters == 0) { it.remove(); evicted++ } }
    }
}
