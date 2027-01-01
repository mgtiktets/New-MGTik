package ps.mgtik.hotspot.data.servicespackages

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.domain.model.RouterConfig
import ps.mgtik.hotspot.domain.servicespackages.*
import ps.mgtik.hotspot.ops.core.OpsTelemetry
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

data class DeploymentState(
    val catalog: DownloadedArchive? = null,
    val installed: List<RouterPackage> = emptyList(),
    val freeBytes: Long? = null,
    val busy: Boolean = false,
    val step: DeployStep? = null,
    val done: Long = 0,
    val total: Long = 0,
    val stage: StageResult? = null,
    val install: InstallResult? = null,
    /** ملفات npk الموجودة فعلياً على الراوتر وتنتظر إعادة التشغيل. */
    val pendingFiles: Map<String, Long> = emptyMap(),
    val error: String? = null,
    /** مضيف الراوتر الذي تخصّه هذه الحالة. */
    val host: String? = null
)

/**
 * عملية نشر واحدة في كل مرة، بنطاق مستقل عن الشاشة: الخروج من الشاشة لا يقطع النقل أو انتظار إعادة التشغيل.
 * لا تنجو الحالة من إغلاق التطبيق؛ ما بقي على الراوتر يُقرأ منه من جديد.
 */
@Singleton
class DeploymentController @Inject constructor(
    @ApplicationContext context: Context,
    private val repository: ServicesPackagesRepository
) {
    private val source = OfficialPackageSource(File(context.cacheDir, "routeros-packages"))
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private val _state = MutableStateFlow(DeploymentState())
    val state: StateFlow<DeploymentState> = _state.asStateFlow()

    private fun engine(config: RouterConfig) = DeploymentEngine(
        engine = repository.engine,
        uploader = { port, file, progress ->
            val context = currentCoroutineContext()
            runInterruptible(Dispatchers.IO) {
                FtpClient(config.host, port).use { ftp ->
                    ftp.login(config.username, config.password)
                    ftp.upload(file, file.name) { context.ensureActive(); progress(it) }
                }
            }
        },
        record = OpsTelemetry::record
    )

    private fun launch(config: RouterConfig, block: suspend (DeploymentEngine, RouterSession) -> Unit) {
        if (_state.value.busy) return
        // تغيّر الراوتر: لا تُنقل نتائج أو فهرس من راوتر إلى آخر
        if (_state.value.host != config.host) _state.value = DeploymentState(host = config.host)
        _state.update { it.copy(busy = true, error = null, step = null, done = 0, total = 0) }
        job = scope.launch {
            try {
                block(engine(config), repository.session(config))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(error = e.message ?: e.javaClass.simpleName) }
            } finally {
                _state.update { it.copy(busy = false, step = null) }
            }
        }
    }

    fun loadCatalog(config: RouterConfig) = launch(config) { engine, session ->
        _state.update { it.copy(catalog = null, stage = null, install = null, step = DeployStep.PREFLIGHT) }
        val inventory = when (val r = repository.inventory(config)) {
            is AppResult.Success -> r.data
            is AppResult.Error -> { _state.update { it.copy(error = r.error.message) }; return@launch }
            is AppResult.Loading -> return@launch
        }
        val request = PackageCatalog.request(inventory.system)
        val installed = inventory.packages
        if (request == null || installed == null) {
            _state.update { it.copy(error = "version=${inventory.system?.version} arch=${inventory.system?.architecture}") }
            return@launch
        }
        refreshFiles(engine, session)
        _state.update { it.copy(step = DeployStep.DOWNLOAD) }
        val archive = source.fetch(request) { done, total -> _state.update { it.copy(done = done, total = total) } }
        _state.update { it.copy(catalog = archive, installed = installed, freeBytes = inventory.system?.freeStorageBytes) }
    }

    fun transfer(config: RouterConfig, selected: List<CatalogPackage>, allowEnableFtp: Boolean) = launch(config) { engine, session ->
        val archive = _state.value.catalog ?: return@launch
        _state.update { it.copy(stage = null, install = null, step = DeployStep.DOWNLOAD) }
        val files = selected.map { it to source.extract(archive, it) }
        try {
            val result = engine.stage(session, archive, files, allowEnableFtp) { step, done, total ->
                _state.update { it.copy(step = step, done = done, total = total) }
            }
            _state.update { it.copy(stage = result) }
        } finally {
            files.forEach { it.second.delete() }
        }
        refreshFiles(engine, session)
    }

    /** يُستدعى بعد موافقة المستخدم على إعادة التشغيل فقط. */
    fun rebootAndInstall(config: RouterConfig) = launch(config) { engine, session ->
        val staged = _state.value.stage as? StageResult.Staged ?: return@launch
        val version = _state.value.catalog?.request?.version ?: return@launch
        val result = engine.install(session, staged.files, version) { step -> _state.update { it.copy(step = step, done = 0, total = 0) } }
        _state.update {
            it.copy(
                install = result,
                // يبقى التجهيز قابلاً لإعادة المحاولة فقط إن لم يُرسل أمر إعادة التشغيل
                stage = if (result is InstallResult.NotStarted) it.stage else null,
                catalog = if (result == InstallResult.Installed) null else it.catalog
            )
        }
        refreshFiles(engine, session)
    }

    fun deleteFile(config: RouterConfig, fileName: String) = launch(config) { engine, session ->
        if (!engine.removeFile(session, fileName)) _state.update { it.copy(error = fileName) }
        _state.update { s -> s.copy(stage = s.stage.takeUnless { r -> r is StageResult.Staged && r.files.any { it.fileName == fileName } }) }
        refreshFiles(engine, session)
    }

    /** إلغاء التنزيل أو النقل فقط؛ بعد إرسال إعادة التشغيل لا يوقفها شيء. */
    fun cancel() {
        val step = _state.value.step
        if (step == DeployStep.DOWNLOAD || step == DeployStep.TRANSFER) job?.cancel()
    }

    private suspend fun refreshFiles(engine: DeploymentEngine, session: RouterSession) {
        val r = engine.routerFiles(session)
        if (r is AppResult.Success) _state.update { it.copy(pendingFiles = r.data) }
    }
}
