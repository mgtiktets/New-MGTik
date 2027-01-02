package ps.mgtik.hotspot.ui.viewmodel

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.data.hotspot.HotspotAddFailure
import ps.mgtik.hotspot.data.hotspot.HotspotSource
import ps.mgtik.hotspot.data.hotspot.RestoreDraft
import ps.mgtik.hotspot.data.local.dao.ArchiveBrowseDao
import ps.mgtik.hotspot.data.local.dao.ProfileCount
import ps.mgtik.hotspot.data.local.entity.HotspotArchiveEntity
import ps.mgtik.hotspot.core.result.ApiError
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.domain.usecase.GetRouterConfigUseCase
import ps.mgtik.hotspot.domain.model.LogSeverity
import ps.mgtik.hotspot.domain.repository.IAuditRepository
import ps.mgtik.hotspot.ui.util.ErrorTranslator
import javax.inject.Inject

data class ArchiveQuery(val text: String = "", val filter: String = "", val limit: Int = ARCHIVE_PAGE) {
    /** حتى ثلاث كلمات يجب أن تتطابق كلها. */
    fun terms(): List<String> {
        val t = text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.take(3)
            .map { "%" + it.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%" }
        return t + List(3 - t.size) { "%%" }
    }
}

const val ARCHIVE_PAGE = 50

internal fun nextArchiveLimit(current: Int): Int =
    if (current < 0) ARCHIVE_PAGE else if (current > Int.MAX_VALUE - ARCHIVE_PAGE) Int.MAX_VALUE else current + ARCHIVE_PAGE

data class ArchiveUi(
    val selected: Set<String> = emptySet(),
    val progress: HotspotBulkProgress? = null,
    val busy: Boolean = false,
    @StringRes val messageResId: Int? = null,
    val messageArgs: List<String> = emptyList(),
    val failures: List<HotspotAddFailure> = emptyList(),
    /** أسماء وProfiles الراوتر الحالي لمراجعة الاسترجاع؛ null = تعذّرت قراءتها. */
    val routerNames: Set<String>? = null,
    val routerProfiles: List<String>? = null
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class HotspotArchiveViewModel @Inject constructor(
    private val dao: ArchiveBrowseDao,
    private val source: HotspotSource,
    private val getRouterConfig: GetRouterConfigUseCase,
    private val auditRepository: IAuditRepository
) : ViewModel() {

    val query = MutableStateFlow(ArchiveQuery())
    val ui = MutableStateFlow(ArchiveUi())

    val items = query.flatMapLatest { q -> val (a, b, c) = q.terms(); dao.page(q.filter, a, b, c, q.limit) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val stats = query.map { it.copy(limit = 0) }.distinctUntilChanged()
        .flatMapLatest { q -> val (a, b, c) = q.terms(); dao.stats(q.filter, a, b, c) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    // تغيير البحث أو المرشّح يلغي التحديد كي لا يُنفَّذ إجراء على عناصر غير ظاهرة
    fun setText(text: String) { query.update { it.copy(text = text, limit = ARCHIVE_PAGE) }; clearSelection() }
    fun setFilter(filter: String) { query.update { it.copy(filter = filter, limit = ARCHIVE_PAGE) }; clearSelection() }
    fun loadMore() = query.update { it.copy(limit = nextArchiveLimit(it.limit)) }

    fun toggle(id: String) = ui.update { it.copy(selected = if (id in it.selected) it.selected - id else it.selected + id) }
    fun clearSelection() = ui.update { it.copy(selected = emptySet()) }
    fun clearMessage() = ui.update { it.copy(messageResId = null, failures = emptyList()) }

    fun selectAll() {
        viewModelScope.launch {
            val q = query.value
            val (a, b, c) = q.terms()
            val ids = dao.ids(q.filter, a, b, c).toSet()
            ui.update { it.copy(selected = ids) }
        }
    }

    suspend fun rows(ids: Collection<String>): List<HotspotArchiveEntity> =
        ids.chunked(500).flatMap { dao.byIds(it) }.sortedBy { it.username.lowercase() }

    suspend fun profileCounts(): List<ProfileCount> {
        val q = query.value
        val (a, b, c) = q.terms()
        return dao.profileCounts(q.filter, a, b, c)
    }

    /** حذف نهائي من الأرشيف المحلي فقط (لا يمس الراوتر). */
    fun deletePermanently(ids: Collection<String>) {
        val targets = ids.distinct()
        if (targets.isEmpty() || ui.value.busy) return
        ui.update { it.copy(busy = true, messageResId = null, messageArgs = emptyList()) }
        viewModelScope.launch {
            var deleted = 0
            try {
                targets.chunked(500).forEach { chunk -> deleted += dao.delete(chunk) }
                withContext(NonCancellable) {
                    runCatching {
                        auditRepository.logAction(
                            "hotspot.archive.delete_permanent",
                            "Deleted archive records: $deleted of ${targets.size}",
                            if (deleted == targets.size) LogSeverity.WARNING else LogSeverity.ERROR
                        )
                    }
                }
                ui.update {
                    it.copy(
                        busy = false,
                        selected = it.selected - targets.toSet(),
                        messageResId = R.string.arch_deleted_fmt,
                        messageArgs = listOf(deleted.toString())
                    )
                }
            } catch (e: CancellationException) {
                withContext(NonCancellable) {
                    runCatching {
                        auditRepository.logAction(
                            "hotspot.archive.delete_permanent",
                            "Deletion cancelled after removing $deleted of ${targets.size} archive records",
                            if (deleted > 0) LogSeverity.WARNING else LogSeverity.INFO
                        )
                    }
                }
                ui.update { it.copy(busy = false, progress = null, selected = emptySet()) }
                throw e
            } catch (e: Exception) {
                withContext(NonCancellable) {
                    runCatching {
                        auditRepository.logAction(
                            "hotspot.archive.delete_permanent",
                            "Deletion failed after removing $deleted of ${targets.size} archive records",
                            LogSeverity.ERROR
                        )
                    }
                }
                ui.update { it.copy(busy = false, selected = emptySet(), messageResId = R.string.arch_storage_error, messageArgs = emptyList()) }
            }
        }
    }

    fun loadRouterInfo() {
        ui.update { it.copy(routerNames = null, routerProfiles = null) }
        viewModelScope.launch {
            try {
                val cfg = getRouterConfig().first().takeIf { it.host.isNotBlank() } ?: return@launch
                val users = (source.listUsers(cfg) as? AppResult.Success)?.data?.map { it.name.lowercase() }?.toSet()
                val profiles = (source.listProfiles(cfg) as? AppResult.Success)?.data?.map { it.name }
                ui.update { it.copy(routerNames = users, routerProfiles = profiles) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // null تعني أن المقارنة مع الراوتر غير متاحة؛ لا نعرض قائمة قديمة على أنها حديثة.
                ui.update { it.copy(routerNames = null, routerProfiles = null) }
            }
        }
    }

    fun restore(drafts: List<RestoreDraft>) {
        if (ui.value.busy || drafts.isEmpty()) return
        ui.update { it.copy(busy = true, progress = HotspotBulkProgress(0, drafts.size), failures = emptyList()) }
        viewModelScope.launch {
            val result: AppResult<ps.mgtik.hotspot.data.hotspot.HotspotBulkOpResult> = try {
                val cfg = getRouterConfig().first().takeIf { it.host.isNotBlank() }
                    ?: run {
                        ui.update { it.copy(busy = false, progress = null, messageResId = R.string.arch_no_router, messageArgs = emptyList()) }
                        return@launch
                    }
                source.restoreUsers(
                    cfg, drafts,
                    // تثبيت علامة الاسترجاع محلياً لا يُقطع بإلغاء واجهة المستخدم بعد نجاح الإضافة على الراوتر.
                    // يبقى فشل التخزين المحلي غير مؤثر في نتيجة أمر الراوتر؛ وفحص الاسم يمنع إنشاء نسخة مكررة عند المحاولة لاحقاً.
                    onRestored = { id ->
                        withContext(NonCancellable) {
                            try {
                                dao.markRestored(id, System.currentTimeMillis())
                            } catch (_: Exception) {
                                Unit
                            }
                        }
                    },
                    onProgress = { done, total -> ui.update { it.copy(progress = HotspotBulkProgress(done, total)) } }
                )
            } catch (e: CancellationException) {
                ui.update { it.copy(busy = false, progress = null) }
                throw e
            } catch (e: Exception) {
                AppResult.Error(ApiError.mapThrowable(e))
            }
            withContext(NonCancellable) {
                try {
                    when (result) {
                        is AppResult.Success -> auditRepository.logAction("hotspot.archive.restore", "Restored: ${result.data.done}; failed: ${result.data.failures.size}; not attempted: ${result.data.notAttempted}", if (result.data.complete) LogSeverity.INFO else LogSeverity.WARNING)
                        is AppResult.Error -> auditRepository.logAction("hotspot.archive.restore", "Archive restore failed", LogSeverity.WARNING)
                        is AppResult.Loading -> Unit
                    }
                } catch (_: Exception) { /* لا يغيّر فشل سجل التدقيق نتيجة الاسترجاع */ }
            }
            ui.update {
                when (result) {
                    is AppResult.Success -> it.copy(
                        busy = false, progress = null, selected = emptySet(), failures = result.data.failures,
                        messageResId = R.string.arch_restored_fmt,
                        messageArgs = listOf(result.data.done.toString(), (result.data.failures.size + result.data.notAttempted).toString())
                    )
                    is AppResult.Error -> it.copy(busy = false, progress = null, messageResId = ErrorTranslator.resIdOf(result.error), messageArgs = emptyList())
                    is AppResult.Loading -> it.copy(busy = false, progress = null)
                }
            }
        }
    }
}
