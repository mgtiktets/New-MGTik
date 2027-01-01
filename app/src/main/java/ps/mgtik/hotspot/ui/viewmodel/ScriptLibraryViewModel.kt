package ps.mgtik.hotspot.ui.viewmodel

import kotlinx.coroutines.CancellationException
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.data.local.entity.RouterScriptEntity
import ps.mgtik.hotspot.data.scripts.ScriptLibrary
import ps.mgtik.hotspot.data.scripts.ScriptOutcome
import ps.mgtik.hotspot.ui.util.ErrorTranslator
import javax.inject.Inject

/** مسودة المحرر؛ تعيش في الـ ViewModel فلا تضيع عند تبديل التبويب. */
data class ScriptForm(
    val localId: String? = null, val localName: String = "", val routerName: String = "", val description: String = "",
    val category: String = "", val tags: String = "", val notes: String = "", val content: String = "", val linked: Boolean = false
) {
    companion object {
        fun of(s: RouterScriptEntity) = ScriptForm(
            s.localId, s.localName, s.routerName, s.description, s.category, s.tags, s.notes, s.content,
            linked = s.state != "DRAFT" && s.state != "MISSING"
        )
    }
}

data class ScriptPage(
    val openId: String? = null,
    val form: ScriptForm? = null,
    val initialForm: ScriptForm? = null,
    val busy: Boolean = false,
    val routerKey: String? = null,
    @StringRes val message: Int? = null,
    val detail: String? = null
)

@HiltViewModel
class ScriptLibraryViewModel @Inject constructor(private val library: ScriptLibrary) : ViewModel() {
    val scripts = library.scripts.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    private val _page = MutableStateFlow(ScriptPage())
    val page = _page.asStateFlow()

    fun history(localId: String) = library.history(localId)
    fun open(id: String?) = _page.update { it.copy(openId = id, message = null, detail = null) }
    fun edit(form: ScriptForm) = _page.update { it.copy(form = form, initialForm = form, message = null, detail = null) }
    fun change(form: ScriptForm) = _page.update { it.copy(form = form) }
    fun closeEditor() = _page.update { it.copy(form = null, initialForm = null) }

    fun sync() = op(null) { library.sync() }
    fun publish(id: String, force: Boolean = false) = op(R.string.lib_published) { library.publish(id, force) }
    fun run(id: String) = op(R.string.lib_ran) { library.run(id) }
    fun deleteFromRouter(id: String) = op(R.string.lib_deleted_router) { library.deleteFromRouter(id) }
    fun takeRouterVersion(id: String) = local { library.takeRouterVersion(id) }
    fun deleteLocal(id: String) = local { library.deleteLocal(id); open(null) }

    /** عملية على قاعدة التطبيق: فشلها يظهر رسالة بدل إغلاق التطبيق. */
    private fun local(block: suspend () -> Unit) = viewModelScope.launch {
        try { block() } catch (e: CancellationException) { throw e } catch (e: Exception) { failed(e) }
    }

    private fun failed(e: Exception) = _page.update { it.copy(busy = false, message = R.string.lib_local_error, detail = e.message) }

    fun save(publish: Boolean) {
        val f = _page.value.form ?: return
        if (_page.value.busy) return
        // busy قبل الحفظ: النقر المزدوج كان ينشئ سكربتين
        _page.update { it.copy(busy = true) }
        local {
            val id = library.saveLocal(f.localId, f.localName, f.routerName, f.description, f.category, f.tags, f.notes, f.content)
            _page.update { it.copy(busy = false, form = null, initialForm = null, openId = id, message = R.string.lib_saved_local, detail = null) }
            if (publish) publish(id)
        }
    }

    private fun op(@StringRes done: Int?, block: suspend () -> ScriptOutcome) {
        if (_page.value.busy) return
        _page.update { it.copy(busy = true, message = null, detail = null) }
        viewModelScope.launch {
            val r = try { block() } catch (e: CancellationException) { throw e } catch (e: Exception) { failed(e); return@launch }
            _page.update {
                it.copy(
                    busy = false,
                    routerKey = (r as? ScriptOutcome.Done)?.routerKey ?: it.routerKey,
                    message = when (r) {
                        is ScriptOutcome.Done -> done
                        is ScriptOutcome.Failed -> ErrorTranslator.resIdOf(r.error)
                        ScriptOutcome.NameTaken -> R.string.lib_name_taken
                        ScriptOutcome.Conflict -> R.string.lib_conflict_block
                        ScriptOutcome.Missing -> R.string.lib_missing_block
                        ScriptOutcome.OtherRouter -> R.string.lib_other_router
                    },
                    detail = (r as? ScriptOutcome.Failed)?.error?.message
                )
            }
        }
    }
}
