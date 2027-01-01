package ps.mgtik.hotspot.data.servicespackages

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import ps.mgtik.hotspot.core.network.RouterApi
import ps.mgtik.hotspot.core.network.printSingle
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.domain.servicespackages.*
import ps.mgtik.hotspot.ops.core.OpsEvent
import ps.mgtik.hotspot.ops.core.OpsKind
import ps.mgtik.hotspot.ops.core.OpsSeverity
import ps.mgtik.hotspot.ops.core.OpsSource
import ps.mgtik.hotspot.ops.core.OpsStatus
import java.io.File

/** رفع ملف إلى جذر الراوتر؛ قابل للاستبدال في الاختبارات. */
fun interface FileUploader {
    suspend fun upload(port: Int, file: File, progress: (Long) -> Unit)
}

enum class DeployStep { PREFLIGHT, DOWNLOAD, ENABLE_FTP, TRANSFER, VERIFY_FILES, RESTORE_FTP, REBOOT, RECONNECT, VERIFY_INSTALL }

sealed interface DeployFailure {
    data class Blocked(val block: InstallBlock) : DeployFailure
    /** الإصدار أو المعمارية تغيّرا منذ تنزيل الفهرس. */
    data object RouterChanged : DeployFailure
    /** خدمة FTP معطّلة ولم يوافق المستخدم على تفعيلها مؤقتاً. */
    data object FtpDisabled : DeployFailure
    data object FtpNotEnabled : DeployFailure
    data class Error(val message: String) : DeployFailure
    /** الملف على الراوتر غائب أو حجمه مختلف. */
    data class FileMismatch(val fileName: String) : DeployFailure
}

/** نتيجة التجهيز: الملفات على الراوتر وتُثبَّت عند إعادة التشغيل. */
sealed interface StageResult {
    data class Staged(val files: List<StagedFile>, val ftpLeftEnabled: Boolean) : StageResult
    data class Failed(val step: DeployStep, val reason: DeployFailure, val ftpLeftEnabled: Boolean, val leftoverFiles: List<String>) : StageResult
}

data class StagedFile(val packageName: String, val fileName: String, val sizeBytes: Long)

sealed interface InstallResult {
    data object Installed : InstallResult
    /** لم يُرسل أمر إعادة التشغيل. */
    data class NotStarted(val reason: DeployFailure) : InstallResult
    data class RouterNotBack(val message: String) : InstallResult
    /** الراوتر يرد لكنه لم يُعِد التشغيل. */
    data object RebootNotConfirmed : InstallResult
    data class NotInstalled(val missing: List<String>, val logLines: List<String>) : InstallResult
}

class DeploymentEngine(
    private val engine: ServicesPackagesEngine,
    private val uploader: FileUploader,
    private val record: (OpsEvent) -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
    /** فترات انتظار عودة الراوتر بعد إعادة التشغيل (نحو 6 دقائق). */
    private val reconnectDelaysMs: List<Long> = listOf(20_000L) + List(34) { 10_000L }
) {
    /**
     * ينقل الحزم إلى الراوتر ويتحقق من الحجم. لا يعيد التشغيل. إن فُعِّلت FTP مؤقتاً تُعاد إلى حالتها حتى عند
     * الفشل أو الإلغاء، وأي ملف ناقص يُحذف كي لا يُعالَج عند إعادة تشغيل لاحقة.
     */
    suspend fun stage(
        session: RouterSession,
        archive: DownloadedArchive,
        files: List<Pair<CatalogPackage, File>>,
        allowEnableFtp: Boolean,
        onStep: (DeployStep, Long, Long) -> Unit = { _, _, _ -> }
    ): StageResult {
        val started = clock()
        val names = files.map { it.first.fileName }
        var step = DeployStep.PREFLIGHT
        var enabledByUs = false
        val attempted = mutableListOf<String>()
        fun enter(next: DeployStep) { step = next; onStep(next, 0, 0) }

        suspend fun cleanup(removeFiles: Boolean): List<String> = withContext(NonCancellable) {
            val leftover = mutableListOf<String>()
            if (removeFiles) attempted.forEach { if (!removeFile(session, it)) leftover += it }
            if (enabledByUs) {
                onStep(DeployStep.RESTORE_FTP, 0, 0)
                val restored = engine.applyServiceChange(session, ServiceChange("ftp", disabled = true), ChangeWarning.entries.toSet())
                if (restored is ChangeResult.Verified) enabledByUs = false
            }
            leftover
        }

        suspend fun fail(reason: DeployFailure): StageResult {
            val leftover = cleanup(removeFiles = true)
            log(OP_STAGE, started, names, false, "FAILED at $step: $reason")
            return StageResult.Failed(step, reason, enabledByUs, leftover)
        }

        return try {
            enter(DeployStep.PREFLIGHT)
            val inventory = when (val r = engine.readInventory(session)) {
                is AppResult.Success -> r.data
                is AppResult.Error -> return fail(DeployFailure.Error(r.error.message))
                is AppResult.Loading -> return fail(DeployFailure.Error("loading"))
            }
            if (PackageCatalog.request(inventory.system) != archive.request) return fail(DeployFailure.RouterChanged)
            val installed = inventory.packages ?: return fail(DeployFailure.Error("packages unreadable"))
            PackageCatalog.check(files.map { it.first }, installed, inventory.system?.freeStorageBytes)
                ?.let { return fail(DeployFailure.Blocked(it)) }

            var ftp = inventory.services?.firstOrNull { it.kind == ServiceKind.FTP }
                ?: return fail(DeployFailure.FtpNotEnabled)
            if (ftp.disabled) {
                if (!allowEnableFtp) return fail(DeployFailure.FtpDisabled)
                enter(DeployStep.ENABLE_FTP)
                // يُعدّ مفعَّلاً منا قبل الإرسال: لو انقطع الاتصال بعده يجب أن نحاول إعادته
                enabledByUs = true
                val r = engine.applyServiceChange(session, ServiceChange("ftp", disabled = false), ChangeWarning.entries.toSet())
                if (r !is ChangeResult.Verified) return fail(DeployFailure.FtpNotEnabled)
                ftp = r.after
            }
            val port = ftp.port ?: return fail(DeployFailure.FtpNotEnabled)

            enter(DeployStep.TRANSFER)
            val total = files.sumOf { it.second.length() }
            var before = 0L
            for ((pkg, file) in files) {
                attempted += pkg.fileName
                var error: Exception? = null
                for (attempt in 1..TRANSFER_ATTEMPTS) {
                    try {
                        uploader.upload(port, file) { onStep(DeployStep.TRANSFER, before + it, total) }
                        error = null
                        break
                    } catch (e: CancellationException) { throw e } catch (e: Exception) { error = e }
                }
                error?.let { return fail(DeployFailure.Error(it.message ?: it.javaClass.simpleName)) }
                before += file.length()
            }

            enter(DeployStep.VERIFY_FILES)
            val onRouter = when (val r = routerFiles(session)) {
                is AppResult.Success -> r.data
                is AppResult.Error -> return fail(DeployFailure.Error(r.error.message))
                is AppResult.Loading -> return fail(DeployFailure.Error("loading"))
            }
            files.forEach { (pkg, file) ->
                if (onRouter[pkg.fileName] != file.length()) return fail(DeployFailure.FileMismatch(pkg.fileName))
            }
            cleanup(removeFiles = false)
            log(OP_STAGE, started, names, true, "STAGED ftpLeftEnabled=$enabledByUs")
            StageResult.Staged(files.map { (p, f) -> StagedFile(p.name, p.fileName, f.length()) }, enabledByUs)
        } catch (e: CancellationException) {
            cleanup(removeFiles = true)
            log(OP_STAGE, started, names, false, "CANCELLED at $step")
            throw e
        }
    }

    /**
     * يعيد التشغيل (بموافقة المستدعي) ثم يثبت من الراوتر أنه أقلع من جديد وأن كل حزمة مثبّتة ومفعّلة.
     * أمر إعادة التشغيل لا يُعاد إرساله.
     */
    suspend fun install(session: RouterSession, staged: List<StagedFile>, version: String, onStep: (DeployStep) -> Unit = {}): InstallResult {
        val started = clock()
        val names = staged.map { it.fileName }
        fun done(result: InstallResult): InstallResult {
            log(OP_INSTALL, started, names, result is InstallResult.Installed, result.toString())
            return result
        }

        onStep(DeployStep.PREFLIGHT)
        val onRouter = when (val r = routerFiles(session)) {
            is AppResult.Success -> r.data
            is AppResult.Error -> return done(InstallResult.NotStarted(DeployFailure.Error(r.error.message)))
            is AppResult.Loading -> return done(InstallResult.NotStarted(DeployFailure.Error("loading")))
        }
        staged.forEach { if (onRouter[it.fileName] != it.sizeBytes) return done(InstallResult.NotStarted(DeployFailure.FileMismatch(it.fileName))) }
        val uptimeBefore = (session.run { uptimeSeconds(it) } as? AppResult.Success)?.data
            ?: return done(InstallResult.NotStarted(DeployFailure.Error("uptime unreadable")))

        onStep(DeployStep.REBOOT)
        val rebootSentAt = clock()
        val reboot = session.run { it.action("/system", "reboot") }
        val rejected = (reboot as? AppResult.Error)?.error?.takeIf { it.code == "ERR_ROUTER_REJECTED" || it.code == "ERR_ROUTER_PERMISSION_DENIED" }
        if (rejected != null) return done(InstallResult.NotStarted(DeployFailure.Error(rejected.message)))

        onStep(DeployStep.RECONNECT)
        var lastError = "no answer"
        var sawSameBoot = false
        for (wait in reconnectDelaysMs) {
            delay(wait)
            when (val r = session.probe { uptimeSeconds(it) }) {
                is AppResult.Success -> {
                    val uptime = r.data
                    val elapsed = (clock() - rebootSentAt) / 1000
                    // أقلع من جديد: مدة التشغيل أقل من السابقة أو من الزمن المنقضي منذ الأمر
                    if (uptime != null && (uptime < uptimeBefore || uptime < elapsed)) {
                        onStep(DeployStep.VERIFY_INSTALL)
                        return done(verifyInstalled(session, staged, version))
                    }
                    sawSameBoot = true
                }
                is AppResult.Error -> lastError = r.error.message
                is AppResult.Loading -> Unit
            }
        }
        return done(if (sawSameBoot) InstallResult.RebootNotConfirmed else InstallResult.RouterNotBack(lastError))
    }

    private suspend fun verifyInstalled(session: RouterSession, staged: List<StagedFile>, version: String): InstallResult {
        val read = session.probe { api ->
            val packages = InventoryParser.packages(api.print("/system/package").map { it.toRow() })
            val missing = staged.filter { s ->
                packages.none { it.name == s.packageName && !it.availableOnly && !it.disabled && it.version == version }
            }.map { it.packageName }
            if (missing.isEmpty()) InstallResult.Installed
            else {
                val log = try {
                    api.print("/log").mapNotNull { it.toRow()["message"] }
                        .filter { m -> "package" in m.lowercase() || missing.any { it in m } }.takeLast(5)
                } catch (e: CancellationException) { throw e } catch (e: Exception) { emptyList() }
                InstallResult.NotInstalled(missing, log)
            }
        }
        return when (read) {
            is AppResult.Success -> read.data
            is AppResult.Error -> InstallResult.RouterNotBack(read.error.message)
            is AppResult.Loading -> InstallResult.RouterNotBack("loading")
        }
    }

    /** ملفات npk في جذر الراوتر (اسم ← حجم بالبايت). */
    suspend fun routerFiles(session: RouterSession): AppResult<Map<String, Long>> = session.run { api ->
        api.print("/file").map { it.toRow() }
            .filter { it["name"]?.endsWith(".npk") == true && '/' !in it.getValue("name") }
            .associate { it.getValue("name") to (it["size"]?.toLongOrNull() ?: -1L) }
    }

    /** يعيد true إن ثبت أن الملف غير موجود على الراوتر. */
    suspend fun removeFile(session: RouterSession, fileName: String): Boolean {
        val result = session.run { api ->
            api.print("/file").map { it.toRow() }.firstOrNull { it["name"] == fileName }
                ?.let { api.remove("/file", it[".id"] ?: fileName) }
            api.print("/file").none { it.toRow()["name"] == fileName }
        }
        return (result as? AppResult.Success)?.data == true
    }

    private suspend fun uptimeSeconds(api: RouterApi): Long? = parseUptime(api.printSingle("/system/resource").toRow()["uptime"])

    private fun log(operation: String, startedMs: Long, files: List<String>, ok: Boolean, outcome: String) = record(
        OpsEvent(
            timestampMs = clock(), source = OpsSource.ROUTEROS, kind = OpsKind.EVENT,
            severity = if (ok) OpsSeverity.INFO else OpsSeverity.ERROR, status = if (ok) OpsStatus.SUCCESS else OpsStatus.FAILED,
            operation = operation, module = ServicesPackagesEngine.MODULE, target = files.joinToString(),
            durationMs = clock() - startedMs, responseBody = outcome, errorMessage = if (ok) null else outcome
        )
    )

    private fun JsonObject.toRow(): Row = entries.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.content?.let { k to it } }.toMap()

    companion object {
        const val OP_STAGE = "svcpkg:package-transfer"
        const val OP_INSTALL = "svcpkg:package-install"
        const val TRANSFER_ATTEMPTS = 3
        private val UPTIME = Regex("""^(?:(\d+)w)?(?:(\d+)d)?(?:(\d+)h)?(?:(\d+)m)?(?:(\d+)s)?$""")

        /** "1w2d3h4m5s" ← ثوانٍ. */
        fun parseUptime(text: String?): Long? {
            if (text.isNullOrBlank()) return null
            val g = UPTIME.matchEntire(text.trim())?.groupValues ?: return null
            val n = (1..5).map { g[it].toLongOrNull() ?: 0 }
            return n[0] * 604800 + n[1] * 86400 + n[2] * 3600 + n[3] * 60 + n[4]
        }
    }
}
