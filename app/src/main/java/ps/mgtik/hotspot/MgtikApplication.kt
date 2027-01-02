package ps.mgtik.hotspot

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import ps.mgtik.hotspot.BuildConfig
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.work.Configuration
import dagger.Lazy
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import android.os.StrictMode
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.core.stability.CrashReporting
import ps.mgtik.hotspot.core.stability.UncleanShutdownTracker
import ps.mgtik.hotspot.domain.model.LogSeverity
import ps.mgtik.hotspot.domain.repository.IAuditRepository
import ps.mgtik.hotspot.domain.repository.IAuthRepository
import ps.mgtik.hotspot.data.local.cache.LocalCacheManager
import ps.mgtik.hotspot.domain.repository.IGenerationRepository
import ps.mgtik.hotspot.domain.repository.IOfflineScheduler
import ps.mgtik.hotspot.domain.repository.IRouterStateManager
import javax.inject.Inject

@HiltAndroidApp
class MgtikApplication : Application(), Configuration.Provider {

    // تسريع الإقلاع: Hilt يبني كل حقول @Inject في Application.onCreate على الخيط الرئيسي قبل أول إطار؛ ما لا يلزم قبل
    // ظهور الشاشة صار dagger.Lazy يُبنى عند أول استعمال وعلى خيط الخلفية (appScope) لا على الرئيسي.
    // الحقول الثلاثة غير الكسولة أدناه هي الوحيدة اللازمة للإقلاع: الاتصال وعلامة الإغلاق والإشعار الدائم.
    @Inject lateinit var workerFactory: Lazy<HiltWorkerFactory>
    @Inject lateinit var offlineScheduler: Lazy<IOfflineScheduler>
    @Inject lateinit var generationRepository: Lazy<IGenerationRepository>
    @Inject lateinit var localCache: Lazy<LocalCacheManager>
    @Inject lateinit var appPreferences: Lazy<ps.mgtik.hotspot.data.local.prefs.AppPreferences>
    @Inject lateinit var routerStateManager: IRouterStateManager
    @Inject lateinit var uncleanShutdownTracker: UncleanShutdownTracker
    @Inject lateinit var opsCrashImporter: Lazy<ps.mgtik.hotspot.ops.android.OpsCrashImporter>
    @Inject lateinit var opsRouterObserver: Lazy<ps.mgtik.hotspot.ops.monitor.RouterOpsObserver>
    @Inject lateinit var opsRecorder: Lazy<ps.mgtik.hotspot.ops.core.OpsRecorder>
    @Inject lateinit var routerConnectionManager: Lazy<ps.mgtik.hotspot.core.network.RouterConnectionManager>
    @Inject lateinit var auditRepository: Lazy<IAuditRepository>
    @Inject lateinit var authRepository: Lazy<IAuthRepository>
    @Inject lateinit var connectionNotifier: ps.mgtik.hotspot.data.notification.ConnectionNotifier
    @Inject lateinit var deviceMonitorService: Lazy<ps.mgtik.hotspot.data.discovery.DeviceMonitorService>
    @Inject lateinit var supportNotifier: Lazy<ps.mgtik.hotspot.data.notification.SupportNotifier>
    @Inject lateinit var dbBackupScheduler: Lazy<ps.mgtik.hotspot.data.dbbackup.BackupScheduler>
    @Inject lateinit var cleanupScheduler: Lazy<ps.mgtik.hotspot.data.cleanup.schedule.CleanupScheduler>
    @Inject lateinit var dbBackupService: Lazy<ps.mgtik.hotspot.data.dbbackup.UmBackupService>
    @Inject lateinit var backupPolicyManager: Lazy<ps.mgtik.hotspot.data.backuppolicy.BackupPolicyManager>
    @Inject lateinit var usageScheduler: Lazy<ps.mgtik.hotspot.data.usage.UsageCollectionScheduler>
    @Inject lateinit var opsAlertScheduler: Lazy<ps.mgtik.hotspot.ops.work.OpsAlertScheduler>
    @Inject lateinit var routerOutageNotifier: Lazy<ps.mgtik.hotspot.data.notification.RouterOutageNotifier>
    @Inject lateinit var notificationRepository: Lazy<ps.mgtik.hotspot.domain.repository.INotificationRepository>
    @Inject lateinit var notificationPublisher: Lazy<ps.mgtik.hotspot.domain.repository.INotificationPublisher>
    @Inject lateinit var fileStorageMonitor: Lazy<ps.mgtik.hotspot.data.files.FileStorageMonitor>
    @Inject lateinit var dbMaintenance: Lazy<ps.mgtik.hotspot.data.local.maintenance.DbMaintenance>

    @Inject lateinit var connectionStateManager: Lazy<ps.mgtik.hotspot.data.connection.ConnectionStateManager>

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setWorkerFactory(workerFactory.get()).build()

    override fun onCreate() {
        super.onCreate()
        // إنشاء قنوات الإشعارات كلها مبكراً؛ لا نغيّر القنوات القائمة حتى تبقى تفضيلات Android للمستخدم محفوظة.
        ps.mgtik.hotspot.data.notification.NotificationChannels.ensureAll(this)
        ps.mgtik.hotspot.data.notification.ConnectionNotificationFactory.ensureChannel(this)
        CrashReporting.install(this)
        ps.mgtik.hotspot.ops.android.CrashCapture.install(this, BuildConfig.VERSION_NAME) // يلفّ المعالج أعلاه ويسلّمه دائماً
        if (BuildConfig.DEBUG) enableStrictMode()
        // علامة الإغلاق غير السليم: تُكتب الآن وتُمسح في prepareExit؛ بقاؤها عند الإقلاع يعني أن الجلسة السابقة لم تُغلق بتنظيم
        val previousWasUnclean = uncleanShutdownTracker.onLaunch()
        if (previousWasUnclean) CrashReporting.setKey("previous_exit", "unclean")
        appScope.launch { runCatching { reportUncleanShutdownWhenSignedIn() } }
        // مركز العمليات: ربط المراقب بمدير الراوتر والمسجّل الثابت للسحابة (قبل أي استيراد)
        appScope.launch { runCatching {
            ps.mgtik.hotspot.ops.core.OpsTelemetry.recorder = opsRecorder.get()
            routerConnectionManager.get().observer = opsRouterObserver.get()
        } }
        appScope.launch { runCatching { opsCrashImporter.get().importAll(previousWasUnclean) } } // مركز العمليات: استيراد الانهيارات وأسباب الخروج
        // المنظومة المركزية لاتصال الراوتر: تراقب الجلسة والإعدادات والاتصال طوال حياة العملية (لا مع شاشة بعينها)
        routerStateManager.start()
        // الحالة الموحّدة (راوتر/UM/سحابة) في الخلفية: لا تحجب الإقلاع
        appScope.launch { runCatching { connectionStateManager.get().start() } }
        connectionNotifier.start(appScope) // يدير خدمة الاتصال الدائمة (بخيار صريح): إشعار الخلفية + عدد المتصلين كل 10ث
        // إشعار محلي لرسائل الدعم الجديدة ما دامت العملية حيّة وجلسة المدير قائمة: يُبنى ويبدأ بعد الإقلاع لا قبل أول إطار
        appScope.launch { runCatching { supportNotifier.get().start(appScope) } }
        // دورة حياة التطبيق: المراقبة نبض كل 10ث في المقدمة؛ في الخلفية تتوقف إلا إن كانت خدمة الاتصال الدائمة قائمة
        // (setBackgroundMonitoring) فتستمر، وتُستأنف بنبضة فورية
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                routerStateManager.setAppForeground(true)
                // مراقبة الأجهزة المسجّلة تعمل أثناء استخدام التطبيق حتى دون تفعيل الإشعار الدائم.
                // الخدمة الدائمة تشارك الحلقة نفسها عند السماح لها بالعمل في الخلفية.
                runCatching { deviceMonitorService.get().ensureStarted() }
            }
            override fun onStop(owner: LifecycleOwner) {
                routerStateManager.setAppForeground(false)
                // لا نوقف المراقبة إذا كانت خدمة الاتصال الدائمة قد تولّت استمرارها بالخلفية.
                if (!ps.mgtik.hotspot.data.notification.ConnectionMonitorService.running) {
                    runCatching { deviceMonitorService.get().stop() }
                }
            }
        })
        // ما تراكم أثناء إغلاق التطبيق يُنفَّذ الآن، والدورة الدورية شبكة أمان لما يتعطل لاحقاً
        // تهيئة WorkManager وقاعدته كانت على الخيط الرئيسي هنا؛ صارت في الخلفية
        appScope.launch { runCatching { offlineScheduler.get().run { schedulePeriodicSync(); scheduleSync() } } }
        // النسخ الاحتياطي المجدول لقاعدة User Manager: يضمن وجود العامل الدوري إن كانت الجدولة مفعّلة (لا يلغي ما يعمل)
        appScope.launch { runCatching { dbBackupService.get().recoverAfterProcessStart() }; runCatching { dbBackupScheduler.get().ensureScheduled() }; runCatching { backupPolicyManager.get().bootstrap() } }
        // مجدولات التنظيف (User Manager وRouter): العامل الدوري يُنشأ فقط إن وُجد مجدول مفعّل
        appScope.launch { runCatching { cleanupScheduler.get().ensureScheduled() } }
        // كاش بتواريخ بتنسيق قديم يُحذف (يعاد ملؤه من السحابة) كي لا يختلط بالجديد في الترتيب النصي
        appScope.launch { runCatching { localCache.get().purgeLegacyDateRows() } }
        appScope.launch { runCatching { localCache.get().purgeDemoSubscriptions() } }
        // سياسة الاحتفاظ: سجلات التدقيق المحلية INFO الأقدم من 90 يوماً تُنظَّف آلياً (غير INFO تبقى)، بعد الإقلاع بقليل كي لا تزاحمه
        appScope.launch { kotlinx.coroutines.delay(60_000L); runCatching { auditRepository.get().pruneInfoLogs() } }
        // افتراضات توليد لباقات محذوفة (مفتاح تفضيلات لكل باقة) تُزال بعد أن يمتلئ كاش الباقات
        appScope.launch { kotlinx.coroutines.delay(90_000L); runCatching { appPreferences.get().pruneGenerationDefaults(localCache.get().cachedProfileIds()) } }
        // صيانة القاعدة الدائمة: إغلاق دفعات Hotspot المنقطعة + احتفاظ سجل الدفعات (بعد استئناف الساغات لا قبلها)
        appScope.launch { kotlinx.coroutines.delay(120_000L); runCatching { dbMaintenance.get().run() } }
        routerOutageNotifier.get().start(appScope)
        // محرك قياس الاستهلاك: جمع فروق عدّادات الجلسات إلى خانات ساعية/يومية في Room (لا Firestore)
        appScope.launch { runCatching { usageScheduler.get().start(appScope) } }
        appScope.launch { runCatching { opsAlertScheduler.get().ensureScheduled() } }
        appScope.launch { runCatching { fileStorageMonitor.get().ensureScheduled() } } // الفحص اليومي للمساحة إن كان مفعّلاً
        // سجل الإشعارات المحلي: ما كُتب دون شبكة/جلسة يُرفع إلى Firestore ويُتبنّى، وتُطبَّق سياسة الاحتفاظ (بعد الإقلاع بقليل)
        appScope.launch { kotlinx.coroutines.delay(20_000L); runCatching { notificationRepository.get().syncPending() } }
        // استعادة إشعارات شريط Android التي حُفظت قبل توقف العملية ولم تُسلَّم بعد.
        appScope.launch { runCatching { notificationPublisher.get().recoverPendingTray() } }
        // ساغات التوليد التي قُتل تطبيقها أثناءها تُستأنف من آخر نقطة محفوظة
        appScope.launch { runCatching { generationRepository.get().resumePendingRuns() } }
    }

    /** StrictMode في Debug فقط: يسجّل (لا يُسقط) أي قرص/شبكة على الخيط الرئيسي وتسريبات الموارد. */
    private fun enableStrictMode() {
        StrictMode.setThreadPolicy(StrictMode.ThreadPolicy.Builder().detectAll().penaltyLog().build())
        StrictMode.setVmPolicy(StrictMode.VmPolicy.Builder().detectAll().penaltyLog().build())
    }

    /** يسجّل «إغلاق غير سليم» في AuditRepository عند أول جلسة مصادَق عليها؛ يبقى معلّقاً إن فشل التسجيل. */
    private suspend fun reportUncleanShutdownWhenSignedIn() {
        if (!uncleanShutdownTracker.hasPendingReport()) return
        authRepository.get().sessionState.first { it.isAuthenticated }
        val result = auditRepository.get().logAction(
            "UNCLEAN_SHUTDOWN",
            "Previous session ended without an orderly exit (no prepareExit)",
            LogSeverity.WARNING
        )
        if (result is AppResult.Success) uncleanShutdownTracker.markReported()
    }
}
