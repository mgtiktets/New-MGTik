package ps.mgtik.hotspot.data.notification

import android.annotation.SuppressLint
import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import ps.mgtik.hotspot.core.result.ApiError
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.domain.model.RouterConnectionState
import ps.mgtik.hotspot.domain.repository.IRouterRepository
import ps.mgtik.hotspot.domain.repository.IRouterStateManager
import javax.inject.Inject

/**
 * خدمة الاتصال الدائمة (Foreground Service، النوع specialUse): تُبقي العملية حيّة في الخلفية فتستمر مراقبة الراوتر (نبض 10ث)،
 * وتعرض في الإشعار (شريط الحالة والستارة وشاشة القفل) حالة الاتصال والمعالج/الذاكرة وعدد المستخدمين المتصلين الآن،
 * ويُجدَّد العدد كل 10 ثوانٍ ([ConnectionMonitorPolicy]).
 *
 * يديرها [ConnectionNotifier] فقط: تبدأ بالخيار الصريح في الإعدادات والتطبيق ظاهر (قيد Android 12+ على بدء خدمات المقدمة من الخلفية)،
 * وتتوقف عند إلغاء الخيار أو تسجيل الخروج من الراوتر/عدم الاتصال/عدم الإعداد (خطة None).
 */
@AndroidEntryPoint
class ConnectionMonitorService : Service() {

    @Inject lateinit var routerState: IRouterStateManager
    @Inject lateinit var routerRepository: IRouterRepository
    @Inject lateinit var sessions: ps.mgtik.hotspot.domain.repository.ISessionManager
    @Inject lateinit var supportNotifier: SupportNotifier
    /** مراقبة حضور الأجهزة المسجَّلة تستفيد من بقاء هذه الخدمة؛ الحلقة idempotent. */
    @Inject lateinit var deviceMonitor: ps.mgtik.hotspot.data.discovery.DeviceMonitorService
    @Inject lateinit var networkEngine: ps.mgtik.hotspot.data.network.NetworkEngine

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val liveUsers = MutableStateFlow<LiveUsers>(LiveUsers.Unknown)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ConnectionNotificationFactory.ensureChannel(this)
        deviceMonitor.ensureStarted()
        // startForeground إلزامي خلال ثوانٍ من startForegroundService: إشعار انتقالي ثم تحل محله الخطة الفعلية.
        // منع النظام له (قيد بدء خدمة المقدمة من الخلفية/سحب الإذن) كان يُسقط الخدمة بعطل؛ الآن تتوقف بهدوء وتُعاد المحاولة عند ظهور التطبيق
        try {
            enterForeground(ConnectionNotificationFactory.build(this, ConnectionNotificationPlan.Keep, LiveUsers.Unknown))
        } catch (e: RuntimeException) {
            stopSelf()
            return
        }
        running = true
        routerState.setBackgroundMonitoring(true)
        scope.launch { pollLiveUsers() }
        scope.launch { renderLoop() }
        scope.launch { networkEngine.backgroundLoop() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action != ACTION_EXIT) return START_STICKY
        exitApp()
        return START_NOT_STICKY
    }

    /**
     * «إنهاء التطبيق»: يوقف الاستطلاع، يغلق اتصال الراوتر عبر الإغلاق المنظَّم نفسه، يزيل الإشعار والمهمة ثم يوقف الخدمة.
     * لا يسجّل خروجاً ولا يحذف إعدادات. أعمال WorkManager الدائمة (توليد/طابور/جدولة) تبقى بيد Android حمايةً للبيانات.
     */
    private fun exitApp() {
        if (exitRequested) return
        exitRequested = true
        scope.coroutineContext.cancelChildren()
        supportNotifier.stop()
        scope.launch(Dispatchers.Main) {
            try {
                withTimeoutOrNull(EXIT_TIMEOUT_MS) { sessions.prepareExit() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // الخروج يكتمل حتى لو فشلت خطوة تنظيف
            }
            ServiceCompat.stopForeground(this@ConnectionMonitorService, ServiceCompat.STOP_FOREGROUND_REMOVE)
            (getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager).appTasks.forEach { it.finishAndRemoveTask() }
            stopSelf()
        }
    }

    /**
     * يرسم الإشعار عند كل تغيّر في الخطة أو في العدد، ويعيد نشره كل [ConnectionMonitorPolicy.POLL_MS] ولو لم يتغير شيء:
     * من Android 14 يستطيع المستخدم سحب إشعار الخدمة، وفشل الجلب أو الانقطاع لا يغيّران العدد فكان الإشعار المسحوب لا يعود أبداً.
     * خطة None تُنهي الخدمة.
     */
    private suspend fun renderLoop() {
        val ticker = flow { while (true) { emit(Unit); delay(ConnectionMonitorPolicy.POLL_MS) } }
        combine(routerState.status, liveUsers, ticker) { status, users, _ ->
            ConnectionNotificationPlanner.plan(enabled = true, appVisible = true, status = status) to users
        }
            .collect { (plan, users) ->
                if (exitRequested) return@collect
                when (plan) {
                    ConnectionNotificationPlan.None -> { stopSelf(); return@collect }
                    ConnectionNotificationPlan.Keep -> Unit
                    else -> notifySafely(ConnectionNotificationFactory.build(this, plan, users))
                }
            }
    }

    /** يقرأ المتصلين الآن كل 10 ثوانٍ ما دام الراوتر متصلاً؛ الفشل المتتالي يوسّع الفاصل ثم يعرض «غير معروف». */
    private suspend fun pollLiveUsers() {
        var failures = 0
        while (scope.isActive) {
            val st = routerState.status.first { it.state == RouterConnectionState.CONNECTED && !it.offlineMode && !it.loggedOut }
            val t0 = SystemClock.elapsedRealtime()
            val result = try {
                routerRepository.getLiveSnapshot(st.config, 0L, true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppResult.Error(ApiError.mapThrowable(e))
            }
            val took = SystemClock.elapsedRealtime() - t0
            when (result) {
                is AppResult.Success -> {
                    failures = 0
                    liveUsers.value = LiveUsers.Known(
                        ConnectionMonitorPolicy.connectedCount(result.data), System.currentTimeMillis()
                    )
                }
                is AppResult.Error -> {
                    failures++
                    // آخر رقم يبقى ظاهراً بوقت قراءته؛ بعد إخفاقات متتالية لا نعرض رقماً قديماً كأنه حالي
                    if (failures >= ConnectionMonitorPolicy.UNKNOWN_AFTER_FAILURES) liveUsers.value = LiveUsers.Unknown
                }
                is AppResult.Loading -> Unit
            }
            delay(ConnectionMonitorPolicy.nextDelayMs(took, failures))
        }
    }

    private fun enterForeground(notification: Notification) {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        ServiceCompat.startForeground(this, ConnectionNotificationFactory.NOTIFICATION_ID, notification, type)
    }

    @SuppressLint("MissingPermission") // areNotificationsEnabled() يغطي POST_NOTIFICATIONS
    private fun notifySafely(notification: Notification) {
        try {
            val manager = NotificationManagerCompat.from(this)
            if (manager.areNotificationsEnabled()) manager.notify(ConnectionNotificationFactory.NOTIFICATION_ID, notification)
        } catch (e: SecurityException) {
            // الإذن سُحب أثناء العمل
        } catch (e: RuntimeException) {
            // عطل نظام: الإشعار ثانوي ولا يُسقط الخدمة
        }
    }

    override fun onDestroy() {
        running = false
        routerState.setBackgroundMonitoring(false)
        // عند توقف الخدمة في الخلفية لا تترك حلقة مراقبة يتيمة؛ إن كان التطبيق ظاهراً
        // تتولى MgtikApplication استمرارها ضمن دورة حياة الواجهة.
        if (!androidx.lifecycle.ProcessLifecycleOwner.get().lifecycle.currentState
                .isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) {
            deviceMonitor.stop()
        }
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_EXIT = "ps.mgtik.hotspot.action.EXIT_APP"
        private const val EXIT_TIMEOUT_MS = 10_000L

        /** يمنع [ConnectionNotifier] من إيقاف الخدمة أثناء الإنهاء أو إعادة تشغيلها بعده؛ يُصفَّر عند فتح التطبيق. */
        @Volatile var exitRequested: Boolean = false

        /** الخدمة قائمة الآن (تضبطها الخدمة نفسها)؛ يقرؤها [ConnectionNotifier] كي لا يبدأها مرتين. */
        @Volatile var running: Boolean = false
            private set

        fun start(context: Context) {
            androidx.core.content.ContextCompat.startForegroundService(context, Intent(context, ConnectionMonitorService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, ConnectionMonitorService::class.java))
        }
    }
}
