package ps.mgtik.hotspot.domain.dbbackup

/**
 * BackupEventSink - منفذ إبلاغ أحداث النسخ الاحتياطي لمركز الإشعارات. الخدمات تعتمد المنفذ لا المنتج مباشرة
 * فتبقى قابلة للاختبار على JVM. التطبيق لا يرمي (الإشعار ثانوي).
 */
interface BackupEventSink {
    /** استنفاد محاولات نسخة مجدولة لموعد [slotKey]. */
    suspend fun scheduledFailed(slotKey: String, attempts: Int, code: String)

    /** موعد فائت (الراوتر غير متاح)؛ مرة واحدة لكل موعد. */
    suspend fun scheduledMissed(slotKey: String)

    suspend fun restoreSucceeded(backupName: String)

    /** [unverified] = فشل التحقق بعد load: حالة القاعدة غير مؤكدة (حرج). */
    suspend fun restoreFailed(backupName: String, code: String, detail: String?, unverified: Boolean)
}

object NoopBackupEventSink : BackupEventSink {
    override suspend fun scheduledFailed(slotKey: String, attempts: Int, code: String) = Unit
    override suspend fun scheduledMissed(slotKey: String) = Unit
    override suspend fun restoreSucceeded(backupName: String) = Unit
    override suspend fun restoreFailed(backupName: String, code: String, detail: String?, unverified: Boolean) = Unit
}
