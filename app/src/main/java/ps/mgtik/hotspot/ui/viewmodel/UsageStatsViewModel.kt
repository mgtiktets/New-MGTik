package ps.mgtik.hotspot.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import ps.mgtik.hotspot.data.local.dao.UsageDao
import ps.mgtik.hotspot.data.usage.UsageCollector
import ps.mgtik.hotspot.domain.usage.BucketKind
import ps.mgtik.hotspot.domain.usage.MonthComparison
import ps.mgtik.hotspot.domain.usage.UsageBucketRow
import ps.mgtik.hotspot.domain.usage.UsageMetric
import ps.mgtik.hotspot.domain.usage.UsagePoint
import ps.mgtik.hotspot.domain.usage.UsageSeries
import ps.mgtik.hotspot.domain.usage.UsageSummary
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import javax.inject.Inject

enum class UsagePeriod { DAY, WEEK, MONTH }

data class UsageStatsUiState(
    val period: UsagePeriod = UsagePeriod.DAY,
    val metric: UsageMetric = UsageMetric.DOWNLOAD,
    val month: YearMonth = YearMonth.now(),
    val points: List<UsagePoint> = emptyList(),
    val summary: UsageSummary = UsageSeries.summarize(emptyList()),
    /** إزاحة توقيت الراوتر بالثواني (لعرض ساعات الخانات وأيامها). */
    val offsetSeconds: Long = 0L,
    val lastCollectionMs: Long? = null,
    val refreshing: Boolean = false,
    /** لا بيانات إطلاقاً بعد (لم يجرِ أول جمع): تُعرض رسالة بدء القياس بدل رسم فارغ. */
    val neverCollected: Boolean = true,
    /** رمز آخر محاولة تحديث يدوية فاشلة/غير متصل؛ null = لا شيء. */
    val refreshNote: RefreshNote? = null,
    /** مقارنة الشهر بالسابق (تبويب الشهر فقط). */
    val comparison: MonthComparison? = null
) {
    val canGoNextMonth: Boolean get() = month.isBefore(YearMonth.now())
}

enum class RefreshNote { NOT_CONNECTED, FAILED, NO_NEW_DATA }

/** ViewModel شاشة إحصائيات الاستهلاك: يقرأ الخانات المخزَّنة (Room) ويبني السلاسل بدوال نقية؛ التحديث اليدوي يستدعي الجامع نفسه. */
@HiltViewModel
class UsageStatsViewModel @Inject constructor(
    private val dao: UsageDao,
    private val collector: UsageCollector
) : ViewModel() {

    private data class Selection(val period: UsagePeriod, val metric: UsageMetric, val month: YearMonth, val refreshing: Boolean, val note: RefreshNote?, val nowMs: Long)

    private val period = MutableStateFlow(UsagePeriod.DAY)
    private val metric = MutableStateFlow(UsageMetric.DOWNLOAD)
    private val month = MutableStateFlow(YearMonth.now())
    private val refreshing = MutableStateFlow(false)
    private val note = MutableStateFlow<RefreshNote?>(null)

    /** يجدّد «الآن» كل دقيقة كي تتقدم الساعة الجارية دون تدخل. */
    private val ticker = flow { while (true) { emit(System.currentTimeMillis()); delay(60_000L) } }

    val state: StateFlow<UsageStatsUiState> = combine(
        combine(dao.observeBuckets(BucketKind.HOUR.name, 0L), dao.observeBuckets(BucketKind.DAY.name, 0L), dao.observeState()) { h, d, s -> Triple(h, d, s) },
        combine(period, metric, month, refreshing, note) { p, m, mo, r, n -> arrayOf<Any?>(p, m, mo, r, n) },
        ticker
    ) { stored, sel, now ->
        val (hours, days, st) = stored
        val offset = st?.offsetSeconds ?: ZoneId.systemDefault().rules.getOffset(Instant.ofEpochMilli(now)).totalSeconds.toLong()
        val rows: List<UsageBucketRow> = hours.map { it.toRow() } + days.map { it.toRow() }
        val p = sel[0] as UsagePeriod
        val m = sel[1] as UsageMetric
        val mo = sel[2] as YearMonth
        val points = when (p) {
            UsagePeriod.DAY -> UsageSeries.last24Hours(rows, now, offset)
            UsagePeriod.WEEK -> UsageSeries.last7Days(rows, now, offset)
            UsagePeriod.MONTH -> UsageSeries.month(rows, mo.year, mo.monthValue, now, offset)
        }
        UsageStatsUiState(
            period = p, metric = m, month = mo, points = points, summary = UsageSeries.summarize(points, m),
            offsetSeconds = offset, lastCollectionMs = st?.lastCollectionMs, refreshing = sel[3] as Boolean,
            neverCollected = st == null, refreshNote = sel[4] as RefreshNote?,
            comparison = if (p == UsagePeriod.MONTH) UsageSeries.compareWithPreviousMonth(rows, mo.year, mo.monthValue, now, offset, m) else null
        )
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UsageStatsUiState())

    fun setPeriod(p: UsagePeriod) { period.value = p }
    fun setMetric(m: UsageMetric) { metric.value = m }
    fun previousMonth() { month.value = month.value.minusMonths(1) }
    fun nextMonth() { if (month.value.isBefore(YearMonth.now())) month.value = month.value.plusMonths(1) }
    fun dismissNote() { note.value = null }

    /** يمسح كل بيانات القياس (نقاط الأساس والخانات والحالة)؛ القياس يبدأ من جديد عند أول جمع. */
    fun resetData() { viewModelScope.launch { dao.resetAll() } }

    /** جمع فوري (نفس القفل والمسار المشترك): يُظهر نتيجة موجزة ولا يخلق اتصالاً جديداً. */
    fun refresh() {
        if (refreshing.value) return
        viewModelScope.launch {
            refreshing.value = true
            note.value = when (val r = collector.collectOnce()) {
                is UsageCollector.Result.NotConnected -> RefreshNote.NOT_CONNECTED
                is UsageCollector.Result.Failed -> RefreshNote.FAILED
                is UsageCollector.Result.Done ->
                    if (r.outcome is ps.mgtik.hotspot.domain.usage.UsageCycleOutcome.StaleSample) RefreshNote.NO_NEW_DATA else null
            }
            refreshing.value = false
        }
    }
}
