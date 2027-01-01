package ps.mgtik.hotspot.data.dbbackup

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import ps.mgtik.hotspot.domain.dbbackup.*
import javax.inject.Inject
import javax.inject.Singleton

/**
 * إعدادات النسخ الاحتياطي وحالة الجدولة الدائمة (SharedPreferences، تبقى بعد إعادة التشغيل). الحالة الدائمة للجدولة:
 *  - lastDoneSlot: آخر موعد أُنجز أو تُجوِّز (لا تُنفَّذ المواعيد قبله ولا تتكرر)،
 *  - attempts/attemptSlot: محاولات الفشل للموعد الحالي،
 *  - missedLoggedSlot: آخر موعد سُجّل كفائت (لا تسجيل مكرر عند كل دورة).
 */
@Singleton
class BackupSettingsStore @Inject constructor(@ApplicationContext context: Context) : SettingsPort {
    private val prefs = context.getSharedPreferences("um_db_backup", Context.MODE_PRIVATE)
    private val _flow = MutableStateFlow(load())
    val settings: StateFlow<BackupSettings> = _flow.asStateFlow()

    override fun get(): BackupSettings = _flow.value

    /** يحفظ ويصحّح القيم. تفعيل الجدولة أو تغيير موعدها يعيد ضبط المرجع [BackupSettings.anchorMillis] فلا تُعوَّض مواعيد سابقة. */
    fun update(nowMillis: Long, transform: (BackupSettings) -> BackupSettings): BackupSettings {
        val old = _flow.value
        var new = transform(old).validated()
        val scheduleChanged = new.autoEnabled != old.autoEnabled || new.frequency != old.frequency || new.hour != old.hour ||
            new.minute != old.minute || new.weekday != old.weekday || new.customIntervalHours != old.customIntervalHours
        if (new.autoEnabled && (scheduleChanged || new.anchorMillis <= 0L)) new = new.copy(anchorMillis = nowMillis)
        save(new)
        _flow.value = new
        return new
    }

    fun lastDoneSlot(): Long? = prefs.getLong(K_DONE, 0L).takeIf { it > 0 }
    fun setLastDoneSlot(slot: Long) { prefs.edit().putLong(K_DONE, slot).apply() }
    fun attempts(slot: Long): Int = if (prefs.getLong(K_ATT_SLOT, 0L) == slot) prefs.getInt(K_ATT, 0) else 0
    fun incrementAttempts(slot: Long): Int { val n = attempts(slot) + 1; prefs.edit().putLong(K_ATT_SLOT, slot).putInt(K_ATT, n).apply(); return n }
    fun missedLoggedSlot(): Long = prefs.getLong(K_MISSED, 0L)
    fun setMissedLoggedSlot(slot: Long) { prefs.edit().putLong(K_MISSED, slot).apply() }

    private fun load(): BackupSettings {
        val d = BackupSettings()
        fun <E : Enum<E>> enumOf(key: String, def: E, parse: (String) -> E): E = runCatching { parse(prefs.getString(key, null) ?: return def) }.getOrDefault(def)
        return BackupSettings(
            autoEnabled = prefs.getBoolean("auto", d.autoEnabled),
            frequency = enumOf("freq", d.frequency) { Frequency.valueOf(it) },
            hour = prefs.getInt("hour", d.hour), minute = prefs.getInt("minute", d.minute), weekday = prefs.getInt("weekday", d.weekday),
            customIntervalHours = prefs.getInt("customH", d.customIntervalHours), anchorMillis = prefs.getLong("anchor", 0L),
            retryAttempts = prefs.getInt("retry", d.retryAttempts), missedPolicy = enumOf("missed", d.missedPolicy) { MissedPolicy.valueOf(it) },
            retentionCount = prefs.getInt("keep", d.retentionCount), maxStorageMb = prefs.getInt("maxMb", d.maxStorageMb),
            autoCleanup = prefs.getBoolean("cleanup", d.autoCleanup), namePattern = prefs.getString("pattern", d.namePattern) ?: d.namePattern,
            ftpPort = prefs.getInt("ftpPort", d.ftpPort), deleteRouterCopyAfterDownload = prefs.getBoolean("delRouterCopy", d.deleteRouterCopyAfterDownload),
            backupBeforeRiskyOps = prefs.getBoolean("safety", d.backupBeforeRiskyOps)
        ).validated()
    }

    private fun save(s: BackupSettings) {
        prefs.edit()
            .putBoolean("auto", s.autoEnabled).putString("freq", s.frequency.name).putInt("hour", s.hour).putInt("minute", s.minute)
            .putInt("weekday", s.weekday).putInt("customH", s.customIntervalHours).putLong("anchor", s.anchorMillis).putInt("retry", s.retryAttempts)
            .putString("missed", s.missedPolicy.name).putInt("keep", s.retentionCount).putInt("maxMb", s.maxStorageMb).putBoolean("cleanup", s.autoCleanup)
            .putString("pattern", s.namePattern).putInt("ftpPort", s.ftpPort).putBoolean("delRouterCopy", s.deleteRouterCopyAfterDownload)
            .putBoolean("safety", s.backupBeforeRiskyOps).apply()
    }

    private companion object {
        const val K_DONE = "lastDoneSlot"; const val K_ATT_SLOT = "attSlot"; const val K_ATT = "att"; const val K_MISSED = "missedSlot"
    }
}
