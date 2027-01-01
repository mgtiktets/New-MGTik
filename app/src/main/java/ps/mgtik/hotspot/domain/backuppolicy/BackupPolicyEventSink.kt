package ps.mgtik.hotspot.domain.backuppolicy

/** منفذ إبلاغ نتائج السياسات والتنبيهات الاستباقية لمركز الإشعارات (قابل للاختبار بلا Android). التطبيق لا يرمي. */
interface BackupPolicyEventSink {
    suspend fun runFinished(run: PolicyRun)
    suspend fun alert(alert: BackupAlert, dayKey: String)
}

object NoopBackupPolicyEventSink : BackupPolicyEventSink {
    override suspend fun runFinished(run: PolicyRun) = Unit
    override suspend fun alert(alert: BackupAlert, dayKey: String) = Unit
}

/** أي تنفيذ مجدول يستحق إشعاراً: الفشل والجزئي والفائت فقط. النجاح الروتيني والمؤجَّل والتنفيذ اليدوي صامتة. */
object BackupPolicyEventPlan {
    fun shouldNotify(run: PolicyRun): Boolean =
        run.trigger == PolicyTrigger.SCHEDULED && (run.status == PolicyRunStatus.FAILED || run.status == PolicyRunStatus.PARTIAL || run.status == PolicyRunStatus.MISSED)
}
