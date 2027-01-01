package ps.mgtik.hotspot.ui.viewmodel

import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import ps.mgtik.hotspot.data.governance.ScanSettingsStore
import javax.inject.Inject

@HiltViewModel
class GovernanceScheduleViewModel @Inject constructor(private val store: ScanSettingsStore) : ViewModel() {
    fun read() = store.get()
    fun schedule(enabled: Boolean, hours: Int) = store.schedule(enabled, hours)
}
