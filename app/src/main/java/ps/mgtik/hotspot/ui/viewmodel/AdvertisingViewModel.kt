package ps.mgtik.hotspot.ui.viewmodel

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.domain.advertising.*
import java.util.Locale
import javax.inject.Inject

/**
 * ViewModel وحدة الإعلانات (عدة إعلانات + قوالب). كل العمليات عبر [AdvertisingManager]؛ عملية واحدة في كل مرة،
 * والتأكيدات (تعديل خارجي، استعادة، حذف) تُعاد بها العملية نفسها بعد موافقة المستخدم.
 */
@HiltViewModel
class AdvertisingViewModel @Inject constructor(private val manager: AdvertisingManager) : ViewModel() {

    sealed interface Msg {
        data class Ok(@StringRes val res: Int) : Msg
        data class Err(val code: String, val detail: String?) : Msg
    }

    /** ما ينتظر موافقة المستخدم. */
    sealed interface Confirm {
        object Overwrite : Confirm
        object RestorePage : Confirm
        data class RemoveUnknown(val id: String) : Confirm
        data class RemoveFromRouter(val id: String) : Confirm
        data class DeleteLocal(val id: String) : Confirm
        data class DeleteTemplate(val id: String) : Confirm
    }

    data class UiState(
        val loaded: Boolean = false,
        val busy: Boolean = false,
        val ads: List<StoredAd> = emptyList(),
        val detections: Map<String, AdDetection> = emptyMap(),
        /** Blocks على صفحة Login بلا سجل محلي (من جهاز آخر أو يتيمة). */
        val unknownIds: List<String> = emptyList(),
        val userTemplates: List<AdTemplate> = emptyList(),
        val msg: Msg? = null,
        val confirm: Confirm? = null,
        val pickPage: List<LoginCandidate>? = null
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    /** نصوص القوالب المدمجة بلغة الجهاز. */
    private val texts: TemplateTexts get() = if (Locale.getDefault().language == "ar") TemplateTexts.AR else TemplateTexts.EN
    fun builtInTemplates(): List<AdTemplate> = AdTemplates.builtIn(texts)

    private class Pending(val ok: Int?, val op: suspend (Boolean) -> Unit, val onSuccess: (() -> Unit)?)
    private var pending: Pending? = null
    private var firstRefreshDone = false

    init {
        viewModelScope.launch {
            manager.observe().collect { list ->
                _state.update { it.copy(loaded = true, ads = list) }
                if (list.isNotEmpty() && !firstRefreshDone) { firstRefreshDone = true; refresh() }
            }
        }
        viewModelScope.launch { manager.observeTemplates().collect { t -> _state.update { it.copy(userTemplates = t) } } }
    }

    fun refresh() = launchOp(R.string.ads_ok_checked, keepDetections = true) { _ ->
        val r = manager.refreshAll()
        _state.update { s -> s.copy(detections = r.ads.associate { it.ad.record.id to it.detection }, unknownIds = r.unknownIds) }
    }

    fun create(name: String, spec: AdSpec, install: Boolean, onSuccess: () -> Unit) =
        launchOp(if (install) R.string.ads_ok_installed else R.string.ads_ok_saved, onSuccess = onSuccess) { c ->
            val ad = manager.create(name, spec)
            if (install) manager.install(ad.record.id, c)
        }

    fun save(id: String, name: String, spec: AdSpec, install: Boolean, onSuccess: () -> Unit) =
        launchOp(R.string.ads_ok_updated, onSuccess = onSuccess) { c ->
            val updated = manager.update(id, name, spec, c)
            if (install && updated.record.installedAt == null) manager.install(id, c)
        }

    fun install(id: String) = launchOp(R.string.ads_ok_installed) { c -> manager.install(id, c) }

    fun setEnabled(id: String, enabled: Boolean) =
        launchOp(if (enabled) R.string.ads_ok_enabled else R.string.ads_ok_disabled) { c -> manager.setEnabled(id, enabled, c) }

    fun resetViews(id: String) = launchOp(R.string.ads_ok_reset) { c -> manager.resetViews(id, c) }

    fun duplicate(id: String, copyName: String) = launchOp(R.string.ads_ok_duplicated) { _ -> manager.duplicate(id, copyName) }

    fun saveTemplate(name: String, spec: AdSpec, existingId: String? = null, onSuccess: () -> Unit = {}) =
        launchOp(R.string.ads_ok_template_saved, onSuccess = onSuccess) { _ -> manager.saveTemplate(name, spec, existingId) }

    // ── عمليات تحتاج تأكيداً ──
    fun ask(c: Confirm) = _state.update { it.copy(confirm = c) }

    fun confirmAction() {
        val c = _state.value.confirm ?: return
        _state.update { it.copy(confirm = null) }
        when (c) {
            Confirm.Overwrite -> {
                val p = pending; pending = null
                if (p != null) viewModelScope.launch { exec(p.ok, p.op, true, p.onSuccess, false) }
            }
            Confirm.RestorePage -> launchOp(R.string.ads_ok_restored) { _ -> manager.restoreOriginalPage(true) }
            is Confirm.RemoveUnknown -> launchOp(R.string.ads_ok_removed, keepDetections = true) { _ -> manager.removeUnknown(c.id, true); manager.refreshAll().let { r -> _state.update { s -> s.copy(unknownIds = r.unknownIds) } } }
            is Confirm.RemoveFromRouter -> launchOp(R.string.ads_ok_removed) { k -> manager.removeFromRouter(c.id, k) }
            is Confirm.DeleteLocal -> launchOp(R.string.ads_ok_deleted) { _ -> manager.deleteLocal(c.id) }
            is Confirm.DeleteTemplate -> launchOp(R.string.ads_ok_template_deleted) { _ -> manager.deleteTemplate(c.id) }
        }
    }

    fun pickPage(path: String) {
        viewModelScope.launch {
            try { manager.selectLoginPage(path) } catch (e: AdException) {
                _state.update { it.copy(msg = Msg.Err(e.code, e.message), pickPage = null) }
                pending = null
                return@launch
            }
            val p = pending; pending = null
            _state.update { it.copy(pickPage = null) }
            if (p != null) exec(p.ok, p.op, false, p.onSuccess, false)
        }
    }

    fun dismissDialogs() {
        pending = null
        _state.update { it.copy(confirm = null, pickPage = null) }
    }

    fun clearMessage() = _state.update { it.copy(msg = null) }

    private fun launchOp(ok: Int?, keepDetections: Boolean = false, onSuccess: (() -> Unit)? = null, op: suspend (Boolean) -> Unit) {
        viewModelScope.launch { exec(ok, op, false, onSuccess, keepDetections) }
    }

    private suspend fun exec(ok: Int?, op: suspend (Boolean) -> Unit, confirm: Boolean, onSuccess: (() -> Unit)?, keepDetections: Boolean) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, msg = null) }
        try {
            op(confirm)
            _state.update { s -> s.copy(msg = ok?.let { Msg.Ok(it) }, detections = if (keepDetections) s.detections else emptyMap()) }
            onSuccess?.invoke()
        } catch (e: AdException) {
            when {
                e.code == AdErr.MODIFIED_EXTERNALLY && !confirm -> {
                    pending = Pending(ok, op, onSuccess)
                    _state.update { it.copy(confirm = Confirm.Overwrite) }
                }
                e.code == AdErr.AMBIGUOUS_PAGE -> {
                    val cands = runCatching { manager.loginCandidates() }.getOrNull()
                        .let { it as? AdLoginResolver.Resolution.Ambiguous }?.candidates
                    if (cands != null) {
                        pending = Pending(ok, op, onSuccess)
                        _state.update { it.copy(pickPage = cands) }
                    } else _state.update { it.copy(msg = Msg.Err(e.code, e.message)) }
                }
                else -> _state.update { it.copy(msg = Msg.Err(e.code, e.message)) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.update { it.copy(msg = Msg.Err(AdErr.INTERNAL, e.message)) }
        } finally {
            _state.update { it.copy(busy = false) }
        }
    }
}
