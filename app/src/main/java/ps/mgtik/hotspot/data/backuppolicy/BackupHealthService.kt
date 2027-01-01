package ps.mgtik.hotspot.data.backuppolicy

import kotlinx.coroutines.CancellationException
import ps.mgtik.hotspot.domain.backuppolicy.*
import ps.mgtik.hotspot.domain.dbbackup.BackupRepo
import ps.mgtik.hotspot.domain.dbbackup.BackupStatus
import ps.mgtik.hotspot.domain.dbbackup.DbClock
import java.time.Instant
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

/**
 * يجمع مدخلات [BackupHealth] من المخزن المحلي وآخر ما عُرف عن الراوتر (يعمل دون اتصال) ويبلّغ بالتنبيهات الجديدة مرة واحدة يومياً لكل تنبيه.
 * التنبيهات المعلوماتية (INFO) تُعرض في الشاشة فقط ولا تُرسل إشعاراً.
 */
@Singleton
class BackupHealthService @Inject constructor(
    private val store: BackupPolicyStore,
    private val repo: BackupRepo,
    private val folder: LocalBackupFolder,
    private val clock: DbClock,
    private val events: BackupPolicyEventSink
) {
    suspend fun evaluate(): List<BackupAlert> {
        val now = clock.now()
        val zone = ZoneId.systemDefault()
        val policies = store.policies.value
        val snap = store.snapshot.value
        val umLast = repo.all().filter { it.status == BackupStatus.READY }.maxOfOrNull { it.createdAtMillis }
        val last = buildMap {
            umLast?.let { put(BackupDomain.USER_MANAGER, it) }
            snap.lastConfigBackupMillis.takeIf { it > 0 }?.let { put(BackupDomain.ROUTER_CONFIG, it) }
        }
        val folders = policies.filter { it.enabled && it.destinations.local.enabled && it.destinations.local.treeUri.isNotBlank() }.map { it.destinations.local.treeUri }.distinct()
        val ok = folders.associateWith { folder.isAccessible(it) }
        return BackupHealth.evaluate(HealthInput(now, zone, policies, last, snap.freeBytes, snap.largestBackupBytes, snap.configOnlyOnRam, folder.deviceFreeBytes(), ok))
    }

    suspend fun publishNew() {
        val day = Instant.ofEpochMilli(clock.now()).atZone(ZoneId.systemDefault()).toLocalDate().toString()
        for (a in evaluate()) {
            if (a.severity == AlertSeverity.INFO) continue
            try { events.alert(a, day) } catch (e: CancellationException) { throw e } catch (e: Exception) { /* الإشعار ثانوي */ }
        }
    }
}
