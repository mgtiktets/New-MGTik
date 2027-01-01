package ps.mgtik.hotspot.data.files

import android.content.Context
import android.text.format.Formatter
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.domain.files.CleanupReason
import ps.mgtik.hotspot.domain.files.FileKind
import ps.mgtik.hotspot.domain.files.FileRules
import ps.mgtik.hotspot.domain.files.RouterFile
import ps.mgtik.hotspot.domain.model.NotificationLevel
import ps.mgtik.hotspot.domain.model.NotificationSource
import ps.mgtik.hotspot.domain.model.NotificationTarget
import ps.mgtik.hotspot.domain.notification.AppEvent
import ps.mgtik.hotspot.domain.repository.IAuthRepository
import ps.mgtik.hotspot.domain.repository.INotificationPublisher
import ps.mgtik.hotspot.ops.core.OpsJob
import ps.mgtik.hotspot.ops.work.tracked
import java.io.File
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

enum class FileTask { STORAGE, SAVE_BACKUPS, ARCHIVE_LOGS, CLEAN_TEMP, DUPLICATES }

data class StorageSample(val day: Long, val freeBytes: Long, val totalBytes: Long)

/** قراءات المساحة اليومية (آخر 90) وتنبيه انخفاضها. SharedPreferences؛ لا جدول Room جديد. */
@Singleton
class FileStorageMonitor @Inject constructor(
    @ApplicationContext private val context: Context,
    private val files: RouterFiles,
    private val notifications: INotificationPublisher
) {
    private val prefs = context.getSharedPreferences("file_storage_monitor", Context.MODE_PRIVATE)

    fun enabled(task: FileTask): Boolean = prefs.getBoolean(if (task == FileTask.STORAGE) "enabled" else "task_${task.name}", false)

    fun setEnabled(task: FileTask, on: Boolean) {
        prefs.edit().putBoolean(if (task == FileTask.STORAGE) "enabled" else "task_${task.name}", on).apply()
        ensureScheduled()
    }

    fun savedCopies(): List<File> = listOf(BACKUPS, LOGS).flatMap { File(context.filesDir, it).listFiles().orEmpty().toList() }
        .plus(File(context.cacheDir, "exports").listFiles().orEmpty().filter { it.name.startsWith("mgtik-diagnostic-") })
        .filter { !it.name.endsWith(".part") }.sortedByDescending { it.lastModified() }

    /** ينفّذ المهام المفعّلة. كلها من التطبيق، لا على الراوتر. */
    suspend fun runScheduled() {
        if (enabled(FileTask.STORAGE)) check()
        val all = files.list()
        if (enabled(FileTask.SAVE_BACKUPS)) saveCopies(BACKUPS, all.filter { FileRules.kindOf(it) == FileKind.BACKUP || FileRules.kindOf(it) == FileKind.SCRIPT })
        if (enabled(FileTask.ARCHIVE_LOGS)) saveCopies(LOGS, all.filter { !it.isDirectory && FileRules.isLog(it) })
        if (enabled(FileTask.CLEAN_TEMP)) {
            val now = files.storage().routerNowSeconds ?: return
            // الملفات المؤقتة وحدها؛ النسخ والمكرر لا يُحذفان دون مراجعة
            files.cleanup(FileRules.cleanupCandidates(all, now).filter { it.reason == CleanupReason.TEMPORARY }.map { it.file })
        }
        val day = System.currentTimeMillis() / 86_400_000L
        if (enabled(FileTask.DUPLICATES) && day - prefs.getLong("dup_day", 0) >= 7) {
            val hashes = HashMap<String, String>()
            FileRules.sameSizeGroups(all).flatten().filter { (it.size ?: 0L) <= MAX_HASH_BYTES }.forEach { f ->
                files.withTemp { temp -> hashes[f.name] = files.fetch(f, temp) }
            }
            prefs.edit().putLong("dup_day", day).apply()
            val groups = FileRules.confirmedDuplicates(all, hashes).size
            if (groups > 0) notify(context.getString(R.string.fm_notify_duplicates), context.getString(R.string.fm_notify_duplicates_body, groups), "duplicates_$day")
        }
    }

    /** ينسخ إلى الهاتف ما لم يُحفظ بعد (الاسم والحجم). لا يحذف من الراوتر شيئاً. */
    private suspend fun saveCopies(folder: String, sources: List<RouterFile>) {
        val dir = File(context.filesDir, folder).apply { mkdirs() }
        sources.forEach { f ->
            val dest = File(dir, "${f.size}_${f.name.replace('/', '_')}")
            if (dest.exists() && dest.length() == f.size) return@forEach
            val part = File(dir, dest.name + ".part")
            try { files.fetch(f, part); part.renameTo(dest) } finally { part.delete() }
        }
        dir.listFiles().orEmpty().sortedByDescending { it.lastModified() }.drop(KEEP_SAVED).forEach { it.delete() }
    }

    private suspend fun notify(title: String, message: String, key: String) = notifications.publish(
        AppEvent(
            title = title, message = message, level = NotificationLevel.INFO, source = NotificationSource.ROUTEROS,
            targetType = NotificationTarget.FILES, dedupKey = key
        )
    )

    val thresholdPercent: Int get() = prefs.getInt("threshold", 15)

    fun history(): List<StorageSample> = prefs.getString("history", "").orEmpty().split(';').mapNotNull { row ->
        val p = row.split(',').mapNotNull { it.toLongOrNull() }
        if (p.size == 3) StorageSample(p[0], p[1], p[2]) else null
    }

    /** يسجل قراءة اليوم وينبّه مرة في اليوم إن قلّت الحرة عن العتبة. */
    suspend fun check() {
        val info = files.storage()
        val free = info.freeBytes ?: return
        val total = info.totalBytes?.takeIf { it > 0 } ?: return
        val day = System.currentTimeMillis() / 86_400_000L
        val all = (history().filter { it.day != day } + StorageSample(day, free, total)).takeLast(90)
        prefs.edit().putString("history", all.joinToString(";") { "${it.day},${it.freeBytes},${it.totalBytes}" }).apply()
        if (free * 100 / total < thresholdPercent) {
            notifications.publish(
                AppEvent(
                    title = context.getString(R.string.fm_notify_low_space),
                    message = context.getString(R.string.fm_notify_low_space_body, Formatter.formatShortFileSize(context, free)),
                    level = NotificationLevel.WARNING, source = NotificationSource.ROUTEROS,
                    targetType = NotificationTarget.FILES, dedupKey = "low_space_$day"
                )
            )
        }
    }

    fun ensureScheduled() {
        val wm = WorkManager.getInstance(context)
        if (FileTask.entries.none { enabled(it) }) { wm.cancelUniqueWork(WORK); return }
        val request = PeriodicWorkRequestBuilder<FileStorageWorker>(1, TimeUnit.DAYS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
        wm.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    private companion object {
        const val WORK = "file_storage_daily"
        const val BACKUPS = "router_backups_saved"
        const val LOGS = "router_logs_saved"
        const val KEEP_SAVED = 50
        const val MAX_HASH_BYTES = 5L * 1024 * 1024
    }
}

@HiltWorker
class FileStorageWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val monitor: FileStorageMonitor,
    private val auth: IAuthRepository
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result = tracked(OpsJob.FILE_STORAGE) {
        if (auth.getCurrentUser() == null) { skip("no cloud session"); return@tracked Result.success() }
        try {
            monitor.runScheduled()
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            fail(e)
            if (runAttemptCount >= 3) Result.failure() else Result.retry()
        }
    }
}
