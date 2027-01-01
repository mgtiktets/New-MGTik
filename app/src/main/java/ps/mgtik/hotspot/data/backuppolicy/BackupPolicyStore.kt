package ps.mgtik.hotspot.data.backuppolicy

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import ps.mgtik.hotspot.domain.backuppolicy.*
import javax.inject.Inject
import javax.inject.Singleton

/** آخر ما عُرف عن الراوتر (للتنبيهات حين لا اتصال): المساحة وأكبر نسخة وآخر نسخة إعدادات ونوع التخزين. */
@Serializable
data class RouterSnapshot(
    val freeBytes: Long? = null,
    val largestBackupBytes: Long = 0L,
    val rosVersion: String = "",
    val configOnlyOnRam: Boolean = false,
    val lastConfigBackupMillis: Long = 0L,
    val atMillis: Long = 0L
)

/**
 * تخزين السياسات والقوالب وسجل التشغيل (SharedPreferences + JSON كوحدة التنظيف): لا Room ولا ترحيل مخطط.
 * [updatePolicy] ذرّي على آخر نسخة مخزَّنة: حفظ تعديل من الواجهة لا يمحو حالة تشغيل كتبها العامل في الأثناء.
 */
@Singleton
class BackupPolicyStore @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences("backup_policies", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val policySer = ListSerializer(BackupPolicy.serializer())
    private val templateSer = ListSerializer(BackupTemplate.serializer())
    private val runSer = ListSerializer(PolicyRun.serializer())

    private val _policies = MutableStateFlow(readPolicies())
    val policies: StateFlow<List<BackupPolicy>> = _policies.asStateFlow()
    private val _templates = MutableStateFlow(readTemplates())
    val userTemplates: StateFlow<List<BackupTemplate>> = _templates.asStateFlow()
    private val _runs = MutableStateFlow(readRuns())
    val runs: StateFlow<List<PolicyRun>> = _runs.asStateFlow()
    private val _folder = MutableStateFlow(readFolder())
    /** المجلد المحلي الافتراضي (يُختار مرة واحدة وتستعمله السياسات الجديدة). */
    val defaultFolder: StateFlow<LocalDestination> = _folder.asStateFlow()
    private val _snapshot = MutableStateFlow(readSnapshot())
    val snapshot: StateFlow<RouterSnapshot> = _snapshot.asStateFlow()

    fun get(id: String): BackupPolicy? = _policies.value.firstOrNull { it.id == id }

    @Synchronized fun upsert(p: BackupPolicy) = writePolicies(_policies.value.filterNot { it.id == p.id } + p)

    @Synchronized fun updatePolicy(id: String, transform: (BackupPolicy) -> BackupPolicy): BackupPolicy? {
        val cur = get(id) ?: return null
        val new = transform(cur)
        writePolicies(_policies.value.map { if (it.id == id) new else it })
        return new
    }

    @Synchronized fun delete(id: String) = writePolicies(_policies.value.filterNot { it.id == id })

    @Synchronized fun addRun(run: PolicyRun) {
        val list = (listOf(run) + _runs.value).take(KEEP_RUNS)
        prefs.edit().putString(K_RUNS, json.encodeToString(runSer, list)).apply()
        _runs.value = list
    }

    @Synchronized fun saveTemplate(t: BackupTemplate) = writeTemplates(BackupTemplates.upsert(_templates.value, t))
    @Synchronized fun deleteTemplate(id: String) = writeTemplates(BackupTemplates.remove(_templates.value, id))

    @Synchronized fun setDefaultFolder(d: LocalDestination) {
        prefs.edit().putString(K_FOLDER, json.encodeToString(LocalDestination.serializer(), d)).apply()
        _folder.value = d
    }

    @Synchronized fun updateSnapshot(transform: (RouterSnapshot) -> RouterSnapshot) {
        val s = transform(_snapshot.value)
        prefs.edit().putString(K_SNAP, json.encodeToString(RouterSnapshot.serializer(), s)).apply()
        _snapshot.value = s
    }

    fun legacyMigrated(): Boolean = prefs.getBoolean(K_MIGRATED, false)
    fun setLegacyMigrated() { prefs.edit().putBoolean(K_MIGRATED, true).apply() }

    private fun writePolicies(list: List<BackupPolicy>) {
        prefs.edit().putString(K_POLICIES, json.encodeToString(policySer, list)).apply()
        _policies.value = list
    }

    private fun writeTemplates(list: List<BackupTemplate>) {
        prefs.edit().putString(K_TEMPLATES, json.encodeToString(templateSer, list.filterNot { it.builtIn })).apply()
        _templates.value = list
    }

    private inline fun <T> tolerant(default: T, block: () -> T): T = try { block() }
        catch (e: kotlinx.serialization.SerializationException) { default } catch (e: IllegalArgumentException) { default }

    private fun readPolicies() = tolerant(emptyList()) { json.decodeFromString(policySer, prefs.getString(K_POLICIES, null) ?: "[]") }
    private fun readTemplates() = tolerant(emptyList()) { json.decodeFromString(templateSer, prefs.getString(K_TEMPLATES, null) ?: "[]").filterNot { it.builtIn } }
    private fun readRuns() = tolerant(emptyList()) { json.decodeFromString(runSer, prefs.getString(K_RUNS, null) ?: "[]") }
    private fun readFolder() = tolerant(LocalDestination()) { json.decodeFromString(LocalDestination.serializer(), prefs.getString(K_FOLDER, null) ?: "{}") }
    private fun readSnapshot() = tolerant(RouterSnapshot()) { json.decodeFromString(RouterSnapshot.serializer(), prefs.getString(K_SNAP, null) ?: "{}") }

    private companion object {
        const val KEEP_RUNS = 100
        const val K_POLICIES = "policies"; const val K_TEMPLATES = "templates"; const val K_RUNS = "runs"
        const val K_FOLDER = "folder"; const val K_SNAP = "snapshot"; const val K_MIGRATED = "legacy_migrated"
    }
}
