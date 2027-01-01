package ps.mgtik.hotspot.data.cleanup.schedule

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import ps.mgtik.hotspot.domain.cleanup.CleanupScope
import ps.mgtik.hotspot.domain.cleanup.schedule.CleanupSchedule
import ps.mgtik.hotspot.domain.cleanup.schedule.ScheduleRun
import javax.inject.Inject
import javax.inject.Singleton

/**
 * تخزين المجدولات وسجل تنفيذاتها (SharedPreferences + JSON، كقوالب التنظيف): لا جدول Room جديد ولا ترحيل مخطط.
 * المجدولات في مفتاح لكل تبويب (UM/ROUTER) فلا يتقاطع تبويبان، والسجل مفتاح لكل مجدول (آخر [KEEP_RUNS] تنفيذ).
 * [update] ذرّي على آخر نسخة مخزَّنة: حفظ تعديل من الواجهة لا يمحو حالة تشغيل كتبها العامل في الأثناء.
 */
@Singleton
class CleanupScheduleStore @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences("cleanup_schedules", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val listSer = ListSerializer(CleanupSchedule.serializer())
    private val runSer = ListSerializer(ScheduleRun.serializer())
    private val _all = MutableStateFlow(readAll())
    val all: StateFlow<List<CleanupSchedule>> = _all.asStateFlow()

    fun forScope(scope: CleanupScope): List<CleanupSchedule> = _all.value.filter { it.scope == scope }

    fun get(id: String): CleanupSchedule? = _all.value.firstOrNull { it.id == id }

    @Synchronized
    fun upsert(s: CleanupSchedule) {
        writeScope(s.scope, forScope(s.scope).filterNot { it.id == s.id } + s)
    }

    /** يعدّل المجدول إن وُجد على آخر نسخة مخزَّنة؛ يعيد الجديد أو null. */
    @Synchronized
    fun update(id: String, transform: (CleanupSchedule) -> CleanupSchedule): CleanupSchedule? {
        val cur = get(id) ?: return null
        val new = transform(cur)
        writeScope(cur.scope, forScope(cur.scope).map { if (it.id == id) new else it })
        return new
    }

    @Synchronized
    fun delete(id: String) {
        val cur = get(id) ?: return
        writeScope(cur.scope, forScope(cur.scope).filterNot { it.id == id })
        prefs.edit().remove(runsKey(id)).apply()
    }

    fun runs(id: String): List<ScheduleRun> = decodeRuns(prefs.getString(runsKey(id), null))

    @Synchronized
    fun addRun(run: ScheduleRun) {
        val list = (listOf(run) + runs(run.scheduleId)).take(KEEP_RUNS)
        prefs.edit().putString(runsKey(run.scheduleId), json.encodeToString(runSer, list)).apply()
    }

    private fun writeScope(scope: CleanupScope, list: List<CleanupSchedule>) {
        prefs.edit().putString(scopeKey(scope), json.encodeToString(listSer, list)).apply()
        _all.value = readAll()
    }

    private fun readAll(): List<CleanupSchedule> = CleanupScope.entries.flatMap { sc ->
        try { json.decodeFromString(listSer, prefs.getString(scopeKey(sc), null) ?: "[]") }
        catch (e: kotlinx.serialization.SerializationException) { emptyList() }
        catch (e: IllegalArgumentException) { emptyList() }
    }

    private fun decodeRuns(raw: String?): List<ScheduleRun> = try {
        json.decodeFromString(runSer, raw ?: "[]")
    } catch (e: kotlinx.serialization.SerializationException) { emptyList() } catch (e: IllegalArgumentException) { emptyList() }

    private fun scopeKey(s: CleanupScope) = "schedules_${s.name}"
    private fun runsKey(id: String) = "runs_$id"

    private companion object { const val KEEP_RUNS = 50 }
}
