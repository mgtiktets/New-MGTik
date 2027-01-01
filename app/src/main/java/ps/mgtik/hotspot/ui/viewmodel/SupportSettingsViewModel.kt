package ps.mgtik.hotspot.ui.viewmodel

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.data.customer.CustomerBackfill
import ps.mgtik.hotspot.data.local.prefs.AppPreferences
import ps.mgtik.hotspot.domain.support.PhoneNormalizer
import ps.mgtik.hotspot.domain.support.SupportUserSource
import ps.mgtik.hotspot.domain.support.UsernameTapMode
import ps.mgtik.hotspot.domain.support.VariableSourceMode
import javax.inject.Inject

data class SupportSettingsState(
    val tapMode: UsernameTapMode,
    val defaultSource: SupportUserSource,
    val variableSource: VariableSourceMode,
    val countryCode: String,
    val agentName: String,
    @StringRes val noticeRes: Int? = null
)

/**
 * إعدادات سلوك شاشة الدعم الفني، مركزية في شاشة الإعدادات الرئيسية. مصدر القيم الوحيد AppPreferences
 * (تقرؤه شاشات الدعم نفسها عند الاستعمال)، فلا نسخة ثانية للإعدادات. القيم الافتراضية = السلوك السابق.
 */
@HiltViewModel
class SupportSettingsViewModel @Inject constructor(
    private val prefs: AppPreferences,
    private val backfill: CustomerBackfill
) : ViewModel() {
    private val _state = MutableStateFlow(read())
    val state: StateFlow<SupportSettingsState> = _state.asStateFlow()

    private fun read() = SupportSettingsState(
        tapMode = prefs.supportUsernameTapMode(), defaultSource = prefs.supportDefaultUserSource(),
        variableSource = prefs.supportVariableSourceMode(), countryCode = prefs.phoneCountryCode(), agentName = prefs.supportAgentName()
    )

    fun setTapMode(m: UsernameTapMode) { prefs.setSupportUsernameTapMode(m); _state.update { it.copy(tapMode = m) } }
    fun setDefaultSource(s: SupportUserSource) { prefs.setSupportDefaultUserSource(s); _state.update { it.copy(defaultSource = s) } }
    fun setVariableSource(m: VariableSourceMode) { prefs.setSupportVariableSourceMode(m); _state.update { it.copy(variableSource = m) } }

    /** نفس منطق الحفظ السابق (كان في أدوات الدعم): رمز غير صالح لا يُحفظ، وتغيّره يستلزم إعادة فهرسة التذاكر. */
    fun saveContactSettings(countryCode: String, agentName: String) {
        val clean = PhoneNormalizer.cleanCountryCode(countryCode)
        if (clean == null) { _state.update { it.copy(noticeRes = R.string.crm_country_invalid) }; return }
        prefs.setSupportAgentName(agentName)
        val changed = clean != prefs.phoneCountryCode()
        prefs.setPhoneCountryCode(clean)
        if (changed) backfill.reset()
        _state.update { read().copy(noticeRes = if (changed) R.string.crm_country_changed else R.string.crm_saved) }
    }

    fun clearNotice() = _state.update { it.copy(noticeRes = null) }
}
