package ps.mgtik.hotspot.data.dbbackup

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import ps.mgtik.hotspot.domain.dbbackup.DbBackupException
import ps.mgtik.hotspot.domain.dbbackup.DbErr
import ps.mgtik.hotspot.domain.dbbackup.OpProgress
import ps.mgtik.hotspot.domain.dbbackup.OpType
import javax.inject.Inject
import javax.inject.Singleton

typealias ProgressSink = (OpProgress) -> Unit

/**
 * قفل حصري واحد لكل عمليات قاعدة User Manager (نسخ/استعادة/رفع/حذف/صيانة): لا عمليتان متعارضتان معاً. الطلب الثاني يُرفض فوراً
 * بـ [DbErr.BUSY] (لا انتظار صامت قد يتراكم). المجدول يعيد المحاولة لاحقاً عند BUSY.
 */
@Singleton
class DbOperationGuard @Inject constructor() {
    private val mutex = Mutex()
    private val _active = MutableStateFlow<OpProgress?>(null)
    val active: StateFlow<OpProgress?> = _active.asStateFlow()

    suspend fun <T> exclusive(type: OpType, block: suspend (ProgressSink) -> T): T {
        if (!mutex.tryLock()) throw DbBackupException(DbErr.BUSY, "another database operation is running: ${_active.value?.type}", retryable = true)
        try {
            _active.value = OpProgress(type, "start")
            return block { _active.value = it }
        } finally {
            _active.value = null
            mutex.unlock()
        }
    }
}
