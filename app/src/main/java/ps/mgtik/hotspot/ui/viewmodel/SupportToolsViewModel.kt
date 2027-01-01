package ps.mgtik.hotspot.ui.viewmodel

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.data.customer.CustomerBackfill
import ps.mgtik.hotspot.data.local.prefs.AppPreferences
import ps.mgtik.hotspot.data.support.ImportMode
import ps.mgtik.hotspot.data.support.ReplyTemplate
import ps.mgtik.hotspot.data.support.SupportBackup
import ps.mgtik.hotspot.data.support.SupportStats
import ps.mgtik.hotspot.data.support.SupportStatsSnapshot
import ps.mgtik.hotspot.data.support.TemplateLibrary
import ps.mgtik.hotspot.data.support.TemplateRepository
import ps.mgtik.hotspot.data.support.TopicRepository
import ps.mgtik.hotspot.domain.support.PhoneNormalizer
import javax.inject.Inject

/** رسالة قصيرة للمستخدم (مورد نصي + وسائط) تُعرض في Snackbar. */
data class ToolsNotice(val resId: Int, val args: List<Any> = emptyList())

data class ToolsUiState(
    val library: TemplateLibrary? = null,
    val stats: SupportStatsSnapshot? = null,
    /** نافذة الإحصائيات بالأيام؛ null = الكل. */
    val statsDays: Int? = 30,
    val countryCode: String = PhoneNormalizer.DEFAULT_COUNTRY_CODE,
    val agentName: String = "",
    val backfillDone: Boolean = false,
    val busy: Boolean = false,
    val notice: ToolsNotice? = null
)

/**
 * SupportToolsViewModel - أدوات الدعم: محرر القوالب (CRUD/تصنيفات/استيراد/تصدير)، الإحصائيات المحلية،
 * الإعدادات (رمز الدولة، اسم الموظف)، المسح الخلفي لفهرس العملاء، والنسخ الاحتياطي/الاستعادة الكاملة للبيانات المحلية.
 * كل شيء محلي؛ لا كتابة إلى Firestore من هذه الشاشة إطلاقاً.
 */
@HiltViewModel
class SupportToolsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val templates: TemplateRepository,
    private val topicRepo: TopicRepository,
    private val statsSource: SupportStats,
    private val backup: SupportBackup,
    private val backfill: CustomerBackfill,
    private val prefs: AppPreferences
) : ViewModel() {
    private val _ui = MutableStateFlow(
        ToolsUiState(countryCode = prefs.phoneCountryCode(), agentName = prefs.supportAgentName(), backfillDone = backfill.isDone())
    )
    val ui: StateFlow<ToolsUiState> = _ui.asStateFlow()

    init {
        viewModelScope.launch { runCatching { templates.seedIfNeeded() } }
        viewModelScope.launch { templates.observeLibrary().collect { lib -> _ui.update { it.copy(library = lib) } } }
        loadStats(30)
    }

    fun consumeNotice() = _ui.update { it.copy(notice = null) }
    private fun notice(resId: Int, vararg args: Any) = _ui.update { it.copy(notice = ToolsNotice(resId, args.toList())) }

    // ───────── القوالب ─────────
    fun newTemplateId(): String = templates.newId()

    fun saveTemplate(t: ReplyTemplate) {
        viewModelScope.launch {
            try { templates.save(t); notice(R.string.crm_saved) }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: IllegalArgumentException) { notice(R.string.crm_invalid_template) }
        }
    }

    fun deleteTemplate(id: String) { viewModelScope.launch { templates.delete(id); notice(R.string.crm_deleted) } }
    fun duplicateTemplate(id: String) { viewModelScope.launch { templates.duplicate(id); notice(R.string.crm_duplicated) } }
    fun setFavorite(id: String, fav: Boolean) { viewModelScope.launch { templates.setFavorite(id, fav) } }

    fun addCategory(name: String) { viewModelScope.launch { runCatching { templates.addCategory(name) }.onFailure { notice(R.string.crm_invalid_template) } } }
    fun renameCategory(id: String, name: String) { viewModelScope.launch { runCatching { templates.renameCategory(id, name) }.onFailure { notice(R.string.crm_invalid_template) } } }
    fun deleteCategory(id: String) { viewModelScope.launch { templates.deleteCategory(id); notice(R.string.crm_deleted) } }

    /** تحريك تصنيف خطوة لأعلى/أسفل ضمن الترتيب الحالي. */
    fun moveCategory(id: String, up: Boolean) {
        val ids = _ui.value.library?.categories?.map { it.id }.orEmpty().toMutableList()
        val i = ids.indexOf(id)
        val j = if (up) i - 1 else i + 1
        if (i < 0 || j !in ids.indices) return
        ids[i] = ids[j].also { ids[j] = ids[i] }
        viewModelScope.launch { templates.reorderCategories(ids) }
    }

    // ───────── أنواع المشكلات (بيانات قابلة للإدارة) ─────────
    fun addTopic(label: String, keywords: String) {
        viewModelScope.launch { runCatching { topicRepo.create(label, keywords) }.onSuccess { notice(R.string.crm_saved) }.onFailure { notice(R.string.crm_topic_invalid) } }
    }

    fun updateTopic(code: String, label: String, keywords: String) {
        viewModelScope.launch { runCatching { topicRepo.update(code, label, keywords) }.onSuccess { notice(R.string.crm_saved) }.onFailure { notice(R.string.crm_topic_invalid) } }
    }

    fun deleteTopic(code: String) { viewModelScope.launch { topicRepo.delete(code); notice(R.string.crm_deleted) } }

    /** تحريك نوع خطوة لأعلى/أسفل ضمن الترتيب الحالي (يحدد أيضاً أولوية التعادل عند الاقتراح). */
    fun moveTopic(code: String, up: Boolean) {
        val codes = _ui.value.library?.topics?.map { it.code }.orEmpty().toMutableList()
        val i = codes.indexOf(code)
        val j = if (up) i - 1 else i + 1
        if (i < 0 || j !in codes.indices) return
        codes[i] = codes[j].also { codes[j] = codes[i] }
        viewModelScope.launch { topicRepo.reorder(codes) }
    }

    // ───────── استيراد/تصدير القوالب ─────────
    fun restoreDefaultTemplates() = io {
        val r = templates.restoreDefaults()
        notice(R.string.crm_tpl_restored, r.added)
    }

    fun exportTemplatesTo(uri: Uri) = io {
        val text = templates.exportJson()
        writeText(uri, text)
        notice(R.string.crm_export_done)
    }

    fun importTemplatesFrom(uri: Uri, mode: ImportMode) = io {
        val text = readText(uri, MAX_IMPORT_CHARS)
        if (text == null) { notice(R.string.crm_import_failed); return@io }
        templates.importJson(text, mode).fold(
            onSuccess = { notice(R.string.crm_import_done_fmt, it.added, it.replaced, it.skipped) },
            onFailure = { notice(R.string.crm_import_failed) }
        )
    }

    // ───────── النسخ الاحتياطي الكامل ─────────
    fun exportBackupTo(uri: Uri) = io {
        writeText(uri, backup.export())
        notice(R.string.crm_backup_done)
    }

    fun restoreBackupFrom(uri: Uri) = io {
        val text = readText(uri, SupportBackup.MAX_CHARS)
        if (text == null) { notice(R.string.crm_restore_failed); return@io }
        backup.restore(text).fold(
            onSuccess = {
                _ui.update { s -> s.copy(countryCode = prefs.phoneCountryCode()) }
                notice(R.string.crm_restore_done_fmt, it.profiles, it.templates, it.events)
            },
            onFailure = { notice(R.string.crm_restore_failed) }
        )
    }

    // ───────── الإحصائيات ─────────
    fun loadStats(days: Int?) {
        _ui.update { it.copy(statsDays = days) }
        viewModelScope.launch {
            val since = if (days == null) 0L else System.currentTimeMillis() - days * DAY_MS
            val snap = runCatching { statsSource.snapshot(since) }.getOrNull()
            _ui.update { it.copy(stats = snap) }
        }
    }

    // ───────── الإعدادات والمسح ─────────
    /** دفعة مسح (حتى 10 صفحات من 50) من تذاكر الدعم القديمة لبناء فهرس العملاء؛ يُكمل من حيث توقف. */
    fun runBackfill() {
        if (_ui.value.busy) return
        io {
            val o = backfill.runBatch()
            _ui.update { it.copy(backfillDone = backfill.isDone()) }
            when {
                o.failed -> notice(R.string.crm_backfill_failed)
                o.stalled -> notice(R.string.crm_backfill_stalled)
                o.done -> notice(R.string.crm_backfill_done_fmt, o.tickets, o.indexed)
                else -> notice(R.string.crm_backfill_partial_fmt, o.tickets, o.indexed)
            }
        }
    }

    // ───────── مساعدات ─────────
    private fun io(block: suspend () -> Unit) {
        viewModelScope.launch {
            _ui.update { it.copy(busy = true) }
            try { block() }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { notice(R.string.crm_generic_error) }
            finally { _ui.update { it.copy(busy = false) } }
        }
    }

    private suspend fun writeText(uri: Uri, text: String) = withContext(Dispatchers.IO) {
        context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(text.toByteArray(Charsets.UTF_8)) } ?: error("cannot open output")
    }

    /** يقرأ نصاً بحد أقصى [max] حرفاً؛ null عند التجاوز أو فشل الفتح. */
    private suspend fun readText(uri: Uri, max: Int): String? = withContext(Dispatchers.IO) {
        context.contentResolver.openInputStream(uri)?.use { input ->
            val reader = input.bufferedReader(Charsets.UTF_8)
            val sb = StringBuilder()
            val buf = CharArray(8192)
            while (true) {
                val n = reader.read(buf)
                if (n < 0) break
                sb.append(buf, 0, n)
                if (sb.length > max) return@use null
            }
            sb.toString()
        }
    }

    companion object {
        private const val DAY_MS = 24L * 60 * 60 * 1000
        private const val MAX_IMPORT_CHARS = 5_000_000
    }
}
