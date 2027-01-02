package ps.mgtik.hotspot.data.servicespackages

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import ps.mgtik.hotspot.core.network.RouterApi
import ps.mgtik.hotspot.core.network.RouterCommandRejected
import ps.mgtik.hotspot.core.network.RouterConnectionType
import ps.mgtik.hotspot.core.network.printSingle
import ps.mgtik.hotspot.core.result.ApiError
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.domain.servicespackages.*
import ps.mgtik.hotspot.ops.core.OpsCorrelation
import ps.mgtik.hotspot.ops.core.OpsEvent
import ps.mgtik.hotspot.ops.core.OpsKind
import ps.mgtik.hotspot.ops.core.OpsSeverity
import ps.mgtik.hotspot.ops.core.OpsSource
import ps.mgtik.hotspot.ops.core.OpsStatus

/** تنفيذ كتلة على الاتصال المركزي (RouterConnectionManager). المحرك لا يفتح اتصالاً بنفسه. */
interface RouterSession {
    val useSsl: Boolean
    suspend fun <T> run(longRunning: Boolean = false, block: suspend (RouterApi) -> T): AppResult<T>

    /** قراءة أثناء انتظار عودة الراوتر: لا ترفضها بوابة «غير متصل» ولا يُعاد فيها استعمال اتصال قديم. */
    suspend fun <T> probe(block: suspend (RouterApi) -> T): AppResult<T> = run(false, block)
}

enum class PackageAction(val routerCommand: String) { ENABLE("enable"), DISABLE("disable"), UNINSTALL("uninstall"), UNSCHEDULE("unschedule") }

/** نتيجة موثقة لتغيير الحزمة؛ لا تُسمّى العملية ناجحة إلا بعد قراءة الحالة من الراوتر. */
sealed interface PackageActionResult {
    data class Verified(val packages: List<RouterPackage>, val action: PackageAction) : PackageActionResult
    data class Rejected(val message: String) : PackageActionResult
    data class NotApplied(val packages: List<RouterPackage>) : PackageActionResult
    data class Unknown(val error: ApiError) : PackageActionResult
    data class Failed(val error: ApiError) : PackageActionResult
}

/** نتيجة تغيير خدمة بعد إعادة قراءتها من الراوتر. */
sealed interface ChangeResult {
    /** أُعيدت قراءة الخدمة وهي مطابقة للمطلوب. */
    data class Verified(val after: RouterService) : ChangeResult
    /** لم يُرسل أي أمر. */
    data class Blocked(val plan: ChangePlan) : ChangeResult
    /** ظهرت آثار لم يوافق عليها المستخدم (تغيّرت حالة الراوتر منذ العرض)؛ لم يُرسل أي أمر. */
    data class NeedsReconfirm(val plan: ChangePlan) : ChangeResult
    /** رفض الراوتر الأمر، وأُكّد بالقراءة أن المطلوب لم يُطبَّق. */
    data class Rejected(val message: String) : ChangeResult
    /** لا رفض، لكن القراءة اللاحقة لا تطابق المطلوب. */
    data class NotApplied(val after: RouterService?) : ChangeResult
    /** تعذّرت قراءة الحالة بعد الإرسال: لا يُعرف إن طُبّق. */
    data class Unknown(val error: ApiError) : ChangeResult
    /** فشل قبل إرسال أي أمر. */
    data class Failed(val error: ApiError) : ChangeResult
}

class ServicesPackagesEngine(
    private val record: (OpsEvent) -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
    private val verifyDelaysMs: List<Long> = listOf(0, 1_000, 3_000)
) {
    /** قراءات print فقط، وفشل قسم لا يُسقط البقية. */
    suspend fun readInventory(session: RouterSession): AppResult<Inventory> = session.run { api ->
        val errors = linkedMapOf<Section, String>()
        suspend fun <T> section(key: Section, block: suspend () -> T): T? = try {
            block()
        } catch (e: CancellationException) { throw e }
        catch (e: RouterCommandRejected) { errors[key] = e.routerMessage; null }

        // فشل أول قراءة (/system/resource) بغير رفض = الاتصال نفسه؛ يُرمى ليصنّفه المدير المركزي
        val resource = section(Section.SYSTEM) { api.printSingle("/system/resource").toRow() }
        val board = section(Section.ROUTERBOARD) { api.print("/system/routerboard").firstOrNull()?.toRow() }
        val services = section(Section.SERVICES) { readServices(api) }
        val packages = section(Section.PACKAGES) { InventoryParser.packages(api.print("/system/package").map { it.toRow() }) }
        Inventory(
            readAtMs = clock(),
            link = link(api, session.useSsl),
            system = resource?.let { InventoryParser.system(it, board) },
            services = services,
            packages = packages,
            errors = errors
        )
    }

    /**
     * يغيّر حالة الحزمة بعد إعادة فحص اعتمادياتها ومطابقة ما وافق عليه المستخدم،
     * ثم يتحقق من النتيجة بقراءة مستقلة حتى لا يُعرض نجاح عند انقطاع الاتصال بعد الإرسال.
     */
    suspend fun managePackage(
        session: RouterSession,
        packageName: String,
        action: PackageAction,
        confirmedAssessment: RouterFeatureDependencies.ChangeAssessment
    ): PackageActionResult {
        val id = OpsCorrelation.newId()
        val started = clock()
        var sent = false
        return try {
        val write = session.run { api ->
            require(packageName.matches(Regex("[A-Za-z0-9._-]{1,80}"))) { "Invalid package name" }
            require(!packageName.equals("routeros", ignoreCase = true)) { "The core routeros package is protected" }

            // لا تستخدم لقطة قديمة: اقرأ إصدار النظام والحزم داخل جلسة التنفيذ.
            val system = InventoryParser.system(api.printSingle("/system/resource").toRow(), null)
            val rows = api.print("/system/package")
            val before = InventoryParser.packages(rows.map { it.toRow() })
            val dependencyAction = when (action) {
                PackageAction.ENABLE -> RouterFeatureDependencies.ChangeAction.ENABLE
                PackageAction.DISABLE -> RouterFeatureDependencies.ChangeAction.DISABLE
                PackageAction.UNINSTALL -> RouterFeatureDependencies.ChangeAction.UNINSTALL
                PackageAction.UNSCHEDULE -> RouterFeatureDependencies.ChangeAction.UNSCHEDULE
            }
            val currentAssessment = RouterFeatureDependencies.assessChange(
                packageName, dependencyAction, before, system.version
            )
            if (currentAssessment != confirmedAssessment) {
                throw RouterCommandRejected(
                    "Package state or dependent feature readiness changed after confirmation. Refresh and review the impact again."
                )
            }
            if (currentAssessment.uncertain.isNotEmpty()) {
                throw RouterCommandRejected(
                    "Dependent feature readiness is unknown. Resolve the package or RouterOS version reading before changing this package."
                )
            }

            val target = before.firstOrNull { it.name.equals(packageName, ignoreCase = true) }
                ?: throw RouterCommandRejected("Package not found: $packageName")
            val targetRow = rows.firstOrNull {
                (it["name"] as? JsonPrimitive)?.content?.equals(packageName, ignoreCase = true) == true
            } ?: throw RouterCommandRejected("Package row disappeared: $packageName")
            val targetRef = (targetRow[".id"] as? JsonPrimitive)?.content ?: packageName
            when (action) {
                PackageAction.ENABLE -> {
                    if (target.availableOnly) throw RouterCommandRejected("Package is available but not installed; upload its matching NPK from deployment")
                    if (!target.disabled) throw RouterCommandRejected("Package is already enabled")
                }
                PackageAction.DISABLE -> {
                    if (target.availableOnly) throw RouterCommandRejected("Package is not installed")
                    if (target.disabled) throw RouterCommandRejected("Package is already disabled")
                }
                PackageAction.UNINSTALL -> if (target.availableOnly) throw RouterCommandRejected("Package is not installed")
                PackageAction.UNSCHEDULE -> if (target.scheduled.isNullOrBlank()) throw RouterCommandRejected("No scheduled package action")
            }
            if (action != PackageAction.UNSCHEDULE && !target.scheduled.isNullOrBlank()) {
                throw RouterCommandRejected("Package already has a pending action: ${target.scheduled}")
            }

            sent = true
            api.action("/system/package", action.routerCommand, targetRef)
        }

        val result = if (!sent) {
            val error = (write as? AppResult.Error)?.error
                ?: ApiError.unknownError("Package action was not sent")
            PackageActionResult.Failed(error)
        } else {
            when (val verification = session.probe { api ->
                InventoryParser.packages(api.print("/system/package").map { it.toRow() })
            }) {
                is AppResult.Success -> {
                    val after = verification.data
                    val changed = after.firstOrNull { it.name.equals(packageName, ignoreCase = true) }
                    val applied = when (action) {
                        PackageAction.UNSCHEDULE -> changed != null && changed.scheduled.isNullOrBlank()
                        PackageAction.ENABLE, PackageAction.DISABLE, PackageAction.UNINSTALL ->
                            changed?.scheduled?.contains(action.routerCommand, ignoreCase = true) == true
                    }
                    when {
                        applied -> PackageActionResult.Verified(after, action)
                        write is AppResult.Error && write.error.code == ApiError.CODE_ROUTER_REJECTED ->
                            PackageActionResult.Rejected(write.error.message)
                        else -> PackageActionResult.NotApplied(after)
                    }
                }
                is AppResult.Error -> PackageActionResult.Unknown(verification.error)
                is AppResult.Loading -> PackageActionResult.Unknown(ApiError.unknownError("Package action was sent but read-back did not complete"))
            }
        }
        logPackageAction(id, started, packageName, action, result)
        result
        } catch (e: CancellationException) {
            if (sent) logPackageAction(id, started, packageName, action, PackageActionResult.Unknown(ApiError.unknownError("cancelled after package command")))
            throw e
        }
    }

    private fun logPackageAction(
        id: String,
        startedMs: Long,
        packageName: String,
        action: PackageAction,
        result: PackageActionResult
    ) {
        val (status, response, error) = when (result) {
            is PackageActionResult.Verified -> Triple(true, "VERIFIED scheduled=${result.packages.firstOrNull { it.name.equals(packageName, true) }?.scheduled}", null)
            is PackageActionResult.Rejected -> Triple(false, "REJECTED ${result.message}", result.message)
            is PackageActionResult.NotApplied -> Triple(false, "NOT_APPLIED", "RouterOS did not confirm the requested package state")
            is PackageActionResult.Unknown -> Triple(false, "UNKNOWN ${result.error.message}", result.error.message)
            is PackageActionResult.Failed -> Triple(false, "FAILED ${result.error.message}", result.error.message)
        }
        record(
            event(
                id, startedMs, OP_PACKAGE_ACTION, packageName, status,
                request = "action=${action.routerCommand}",
                response = response,
                error = error
            )
        )
    }

    /**
     * يطبّق تغييراً على خدمة: يقرأ الحالة الحالية ويعيد فحص المنع والتحذيرات عليها، يرسل الأمر، ثم يعيد القراءة
     * للتحقق (حتى لو انقطع الاتصال أثناء الإرسال). [confirmed] الآثار التي وافق عليها المستخدم.
     */
    suspend fun applyServiceChange(session: RouterSession, change: ServiceChange, confirmed: Set<ChangeWarning>): ChangeResult {
        val id = OpsCorrelation.newId()
        val started = clock()
        var sent = false
        var before: RouterService? = null
        return try {
            withContext(OpsCorrelation(id, MODULE, reportsOwnFailures = true)) {
                var blocked: ChangeResult? = null
                var requested = change
                val write = session.run { api ->
                    val services = readServices(api)
                    val plan = ServiceRules.plan(change, services, link(api, session.useSsl))
                    before = plan.before
                    requested = plan.change
                    when {
                        !plan.allowed -> blocked = ChangeResult.Blocked(plan)
                        !confirmed.containsAll(plan.warnings) -> blocked = ChangeResult.NeedsReconfirm(plan)
                        else -> {
                            sent = true
                            send(api, plan.before!!, plan.change)
                        }
                    }
                }
                val result = blocked ?: if (write is AppResult.Error && !sent) ChangeResult.Failed(write.error)
                else verify(session, requested, (write as? AppResult.Error)?.error)
                // طلب تأكيد جديد ليس عملية منفَّذة فلا يُسجَّل
                if (result !is ChangeResult.NeedsReconfirm) log(id, started, change, before, result)
                result
            }
        } catch (e: CancellationException) {
            if (sent) log(id, started, change, before, ChangeResult.Unknown(ApiError.unknownError("cancelled after send")))
            throw e
        }
    }

    /** يطلب من الراوتر نفسه فحص التحديثات ثم يقرأ النتيجة. يحتاج الراوتر إلى إنترنت. */
    suspend fun checkUpdates(session: RouterSession): AppResult<UpdateInfo> {
        val id = OpsCorrelation.newId()
        val started = clock()
        return withContext(OpsCorrelation(id, MODULE, reportsOwnFailures = true)) {
            // فحص التحديثات ينتظر خوادم MikroTik فيتجاوز مهلة القراءة العادية
            val result = session.run(longRunning = true) { api ->
                api.action("/system/package/update", "check-for-updates")
                InventoryParser.update(api.printSingle("/system/package/update").toRow())
            }
            val info = (result as? AppResult.Success)?.data
            val ok = info?.latest != null
            record(
                event(
                    id, started, OP_CHECK_UPDATES, null, ok,
                    request = null,
                    response = info?.let { "installed=${it.installed} latest=${it.latest} status=${it.status}" },
                    error = (result as? AppResult.Error)?.error?.message ?: if (ok) null else info?.status
                )
            )
            result
        }
    }

    private suspend fun readServices(api: RouterApi): List<RouterService> =
        InventoryParser.services(api.print("/ip/service").map { it.toRow() })

    private fun link(api: RouterApi, useSsl: Boolean): ActiveLink {
        val name = when (api.kind) {
            RouterConnectionType.REST -> if (useSsl) "www-ssl" else "www"
            else -> if (useSsl) "api-ssl" else "api"
        }
        return ActiveLink(name, api.port)
    }

    private suspend fun send(api: RouterApi, s: RouterService, change: ServiceChange) {
        val attrs = linkedMapOf<String, Any?>()
        change.disabled?.let { attrs["disabled"] = it }
        change.port?.let { attrs["port"] = it }
        val from = change.allowedFrom?.joinToString(",")
        if (from == null) {
            api.set("/ip/service", s.ref, attrs)
            return
        }
        // اسم خاصية التقييد يختلف بين الإصدارات؛ إن لم يظهر في الصف (قيمة فارغة) يُجرَّب الاسم الثاني عند رفض الأول
        val keys = s.allowedFromKey?.let { listOf(it) } ?: listOf("address", "available-from")
        for ((index, key) in keys.withIndex()) {
            try {
                api.set("/ip/service", s.ref, attrs + (key to from))
                return
            } catch (e: RouterCommandRejected) {
                if (index == keys.lastIndex || !e.routerMessage.contains("unknown parameter", ignoreCase = true)) throw e
            }
        }
    }

    private suspend fun verify(session: RouterSession, change: ServiceChange, writeError: ApiError?): ChangeResult {
        var last: RouterService? = null
        var readError: ApiError? = null
        for (wait in verifyDelaysMs) {
            if (wait > 0) delay(wait)
            when (val r = session.run { readServices(it) }) {
                is AppResult.Success -> {
                    readError = null
                    last = r.data.firstOrNull { it.name == change.serviceName }
                    if (last != null && ServiceRules.matches(change, last)) return ChangeResult.Verified(last)
                    // الرفض الصريح لا يحتاج انتظاراً
                    if (writeError?.code == ApiError.CODE_ROUTER_REJECTED) return ChangeResult.Rejected(writeError.message)
                }
                is AppResult.Error -> readError = r.error
                is AppResult.Loading -> Unit
            }
        }
        return readError?.let { ChangeResult.Unknown(it) } ?: ChangeResult.NotApplied(last)
    }

    private fun log(id: String, startedMs: Long, change: ServiceChange, before: RouterService?, result: ChangeResult) {
        val outcome = when (result) {
            is ChangeResult.Verified -> "VERIFIED ${describe(result.after)}"
            is ChangeResult.Blocked -> "BLOCKED ${result.plan.blocks.joinToString()}"
            is ChangeResult.NeedsReconfirm -> "NEEDS_RECONFIRM ${result.plan.warnings.joinToString()}"
            is ChangeResult.Rejected -> "REJECTED ${result.message}"
            is ChangeResult.NotApplied -> "NOT_APPLIED ${result.after?.let(::describe).orEmpty()}"
            is ChangeResult.Unknown -> "UNKNOWN ${result.error.message}"
            is ChangeResult.Failed -> "FAILED ${result.error.message}"
        }
        val ok = result is ChangeResult.Verified
        record(
            event(
                id, startedMs, OP_SERVICE_SET, change.serviceName, ok,
                request = "before: ${before?.let(::describe) ?: "-"}\nrequested: disabled=${change.disabled} port=${change.port} from=${change.allowedFrom}",
                response = outcome,
                error = if (ok) null else outcome
            )
        )
    }

    private fun describe(s: RouterService) = "disabled=${s.disabled} port=${s.port} from=${s.allowedFrom}"

    private fun event(id: String, startedMs: Long, operation: String, target: String?, ok: Boolean, request: String?, response: String?, error: String?) =
        OpsEvent(
            timestampMs = clock(), source = OpsSource.ROUTEROS, kind = OpsKind.EVENT,
            severity = if (ok) OpsSeverity.INFO else OpsSeverity.ERROR,
            status = if (ok) OpsStatus.SUCCESS else OpsStatus.FAILED,
            correlationId = id, operation = operation, module = MODULE, target = target,
            durationMs = clock() - startedMs, requestBody = request, responseBody = response, errorMessage = error
        )

    private fun JsonObject.toRow(): Row = entries.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.content?.let { k to it } }.toMap()

    companion object {
        const val MODULE = "services_packages"
        const val OP_PREFIX = "svcpkg:"
        const val OP_SERVICE_SET = "svcpkg:service-set"
        const val OP_PACKAGE_ACTION = "svcpkg:package-action"
        const val OP_CHECK_UPDATES = "svcpkg:check-updates"
    }
}
