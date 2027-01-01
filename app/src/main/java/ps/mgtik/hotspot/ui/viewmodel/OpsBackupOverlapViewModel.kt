package ps.mgtik.hotspot.ui.viewmodel

import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import ps.mgtik.hotspot.data.backuppolicy.BackupPolicyStore
import ps.mgtik.hotspot.data.dbbackup.BackupSettingsStore
import ps.mgtik.hotspot.domain.backuppolicy.BackupKind
import ps.mgtik.hotspot.domain.backuppolicy.BackupPolicy
import javax.inject.Inject

/** يكشف تداخل نسخ User Manager: النسخ التلقائي (الإعداد المستقل) مع سياسة مجدولة تنسخ القاعدة نفسها. للعرض فقط. */
@HiltViewModel
class OpsBackupOverlapViewModel @Inject constructor(private val legacy: BackupSettingsStore, store: BackupPolicyStore) : ViewModel() {
    val policies = store.policies

    fun overlaps(list: List<BackupPolicy>): Boolean =
        legacy.get().autoEnabled && list.any { it.enabled && it.isScheduled && BackupKind.UM_DATABASE in it.kinds }
}
