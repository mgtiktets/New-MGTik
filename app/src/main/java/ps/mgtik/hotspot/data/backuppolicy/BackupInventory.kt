package ps.mgtik.hotspot.data.backuppolicy

import kotlinx.coroutines.CancellationException
import ps.mgtik.hotspot.data.routerbackup.RouterBackupService
import ps.mgtik.hotspot.domain.backuppolicy.*
import ps.mgtik.hotspot.domain.dbbackup.BackupRepo
import ps.mgtik.hotspot.domain.dbbackup.DbBackupException
import ps.mgtik.hotspot.domain.dbbackup.DbClock
import ps.mgtik.hotspot.domain.routerbackup.RouterBackupFile
import ps.mgtik.hotspot.domain.routerbackup.RouterBackupInfo
import ps.mgtik.hotspot.domain.routerbackup.RouterFileKind
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

/**
 * [routerLive] = false ⇒ بيانات الراوتر من آخر قراءة ناجحة (أو غائبة) وليست حيّة: الواجهة تقول ذلك ولا تعتبر غياب ملف الراوتر دليلاً على أنه محذوف.
 * [folders] = مجلد → هل هو قابل للوصول الآن.
 */
data class InventoryState(
    val items: List<CatalogItem> = emptyList(),
    val routerInfo: RouterBackupInfo? = null,
    val routerLive: Boolean = false,
    val routerReadAtMillis: Long = 0L,
    val routerError: String? = null,
    val folders: Map<String, Boolean> = emptyMap(),
    val localFiles: Map<String, List<LocalFileEntry>> = emptyMap()
)

/** يوحّد ما هو موجود فعلاً في الأماكن الثلاثة (مخزن UM المشفّر، الراوتر، المجلدات المحلية) في فهرس واحد ويحدّث لقطة الراوتر للتنبيهات. */
@Singleton
class BackupInventory @Inject constructor(
    private val repo: BackupRepo,
    private val router: RouterBackupService,
    private val folder: LocalBackupFolder,
    private val store: BackupPolicyStore,
    private val clock: DbClock
) {
    @Volatile private var cache: Triple<RouterBackupInfo, List<RouterBackupFile>, Long>? = null

    suspend fun load(): InventoryState {
        val now = clock.now()
        val zone = ZoneId.systemDefault()
        var live = false; var err: String? = null
        try {
            val info = router.info(); val files = router.list()
            cache = Triple(info, files, now); live = true
        } catch (e: CancellationException) { throw e }
        catch (e: DbBackupException) { err = e.code }
        catch (e: Exception) { err = e.message ?: e.javaClass.simpleName }
        val c = cache

        val policies = store.policies.value
        val uris = (policies.filter { it.destinations.local.enabled }.map { it.destinations.local.treeUri } + store.defaultFolder.value.treeUri).filter { it.isNotBlank() }.distinct()
        val access = LinkedHashMap<String, Boolean>(); val locals = LinkedHashMap<String, List<LocalFileEntry>>()
        for (u in uris) {
            val ok = folder.isAccessible(u); access[u] = ok
            if (ok) locals[u] = try { folder.list(u) } catch (e: DbBackupException) { access[u] = false; emptyList() }
        }

        val runs = store.runs.value
        val failures = runs.filter { now - it.startedAtMillis < FAIL_WINDOW_MS }
            .flatMap { r -> r.outcomes.filter { !it.ok }.map { FailedEntry(r.startedAtMillis, r.policyId, r.policyName, it.kind, it.location, it.error) } }.take(20)
        val ros = HashMap<String, String>()
        runs.forEach { r -> r.outcomes.filter { it.ok && it.rosVersion.isNotBlank() && it.name.isNotBlank() }.forEach { ros[BackupCatalog.baseKey(it.name, it.kind)] = it.rosVersion } }

        val items = BackupCatalog.build(
            um = repo.all(), router = c?.second.orEmpty(), local = locals.values.flatten().distinctBy { it.ref }, failures = failures,
            policies = policies, rosByName = ros, routerNowSeconds = c?.first?.routerNowSeconds, nowMillis = now, zone = zone
        )
        if (live && c != null) updateSnapshot(c.first, c.second, items, now)
        return InventoryState(items, c?.first, live, c?.third ?: 0L, err, access, locals)
    }

    private fun updateSnapshot(info: RouterBackupInfo, files: List<RouterBackupFile>, items: List<CatalogItem>, now: Long) {
        val configItems = items.filter { it.kind.isRouterFile && it.copy(CopyLocation.ROUTER) != null }
        val newest = configItems.maxOfOrNull { it.createdAtMillis } ?: 0L
        val ramOnly = info.storage.any { it.path.isEmpty() && it.volatile } && files.isNotEmpty() &&
            files.all { f -> !info.storage.any { u -> u.path.isNotEmpty() && f.name.startsWith(u.path + "/") } }
        store.updateSnapshot {
            it.copy(
                freeBytes = info.freeBytes, rosVersion = info.rosVersion, atMillis = now, configOnlyOnRam = ramOnly,
                largestBackupBytes = files.maxOfOrNull { f -> f.sizeBytes ?: 0L } ?: 0L, lastConfigBackupMillis = maxOf(it.lastConfigBackupMillis, newest)
            )
        }
    }

    private companion object { const val FAIL_WINDOW_MS = 30L * 86_400_000 }
}
