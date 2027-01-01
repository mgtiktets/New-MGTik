package ps.mgtik.hotspot.data.generation

import kotlinx.coroutines.flow.first
import ps.mgtik.hotspot.core.network.RouterCommandRejected
import ps.mgtik.hotspot.core.network.RouterOpKind
import ps.mgtik.hotspot.core.result.ApiError
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.data.userman.UserManPlanner
import ps.mgtik.hotspot.data.userman.UserManSource
import ps.mgtik.hotspot.data.userman.UmUserCreateRequest
import ps.mgtik.hotspot.data.userman.UmUser
import ps.mgtik.hotspot.data.userman.UmGeneration
import ps.mgtik.hotspot.domain.usecase.RouterProfileSettings
import ps.mgtik.hotspot.domain.generation.CreateOutcome
import ps.mgtik.hotspot.domain.generation.RouterPort
import ps.mgtik.hotspot.domain.generation.RouterTags
import ps.mgtik.hotspot.domain.generation.SagaError
import ps.mgtik.hotspot.domain.generation.SagaResult
import ps.mgtik.hotspot.domain.generation.StagedVoucher
import ps.mgtik.hotspot.domain.model.UserManConfig
import kotlinx.coroutines.CancellationException
import ps.mgtik.hotspot.domain.generation.UserLimits
import ps.mgtik.hotspot.domain.model.RouterConfig
import ps.mgtik.hotspot.domain.repository.IRouterStateManager
import javax.inject.Inject
import javax.inject.Singleton

/** RouterGateway - منفذ الساغا إلى الراوتر فوق UserManSource (REST على v7 / API على v6). */
@Singleton
class RouterGateway @Inject constructor(
    private val routerState: IRouterStateManager,
    private val userMan: UserManSource
) : RouterPort {

    /** الإعداد من الحالة المركزية (لا قراءة Firestore منفصلة قد تعيد نسخة قديمة بعد تغيير الإعدادات). */
    private fun config(): RouterConfig? =
        routerState.status.value.config.takeIf { it.host.isNotBlank() }

    private val noConfig = SagaError("NO_CONFIG", "Router connection is not configured", false)

    private fun ApiError.toSaga(): SagaError {
        val transient = retryable || code == ApiError.CODE_NETWORK_UNAVAILABLE || code == ApiError.CODE_TIMEOUT
        return SagaError(code, message, transient)
    }

    override suspend fun existingUsernames(): SagaResult<Set<String>> {
        val cfg = config() ?: return SagaResult.Err(noConfig)
        return when (val r = userMan.getUsernamesWithComments(cfg)) {
            is AppResult.Success -> SagaResult.Ok(r.data.map { it.first.lowercase() }.toSet())
            is AppResult.Error -> SagaResult.Err(r.error.toSaga())
            else -> SagaResult.Err(SagaError("ERR_UNEXPECTED", "Unexpected loading state", true))
        }
    }
    override suspend fun existingUsernamesLocal(): SagaResult<Set<String>> {
        val cfg = config() ?: return SagaResult.Err(noConfig)
        return when (val r = userMan.withLocalDialect(cfg, RouterOpKind.BULK) { api, d ->
            d.listUserNames(api).mapTo(HashSet()) { it.first.lowercase() }
        }) {
            is AppResult.Success -> SagaResult.Ok(r.data)
            is AppResult.Error -> SagaResult.Err(r.error.toSaga())
            else -> SagaResult.Err(SagaError("ERR_UNEXPECTED", "Unexpected loading state", true))
        }
    }

    override suspend fun profileSettingsLocal(profileName: String): SagaResult<RouterProfileSettings?> {
        val cfg = config() ?: return SagaResult.Err(noConfig)
        return when (val r = userMan.withLocalDialect(cfg, RouterOpKind.BULK) { api, d ->
            val profile = d.listProfiles(api).firstOrNull { it.name.equals(profileName, true) }
            val pkg = d.listPackages(api).firstOrNull { it.name.equals(profileName, true) }
            if (profile == null || pkg == null) null else RouterProfileSettings(
                downloadKbps = pkg.txKbps, uploadKbps = pkg.rxKbps, sharedUsers = pkg.sharedUsers,
                uptimeSeconds = pkg.uptimeSeconds, transferBytes = pkg.transferBytes,
                limitsKnown = true, limitationLinked = !pkg.limitationOrphaned, sharedUnlimited = pkg.sharedUnlimited,
                startMode = profile.startMode?.let { if (it == ps.mgtik.hotspot.data.userman.UmStartMode.ON_ASSIGN) "assigned" else "first_auth" },
                validitySeconds = profile.validitySeconds, validityUnlimited = profile.validityUnlimited, validityKnown = true
            )
        }) {
            is AppResult.Success -> SagaResult.Ok(r.data)
            is AppResult.Error -> SagaResult.Err(r.error.toSaga())
            else -> SagaResult.Err(SagaError("ERR_UNEXPECTED", "Unexpected loading state", true))
        }
    }

    override suspend fun failedReadinessChecksLocal(): SagaResult<List<String>> {
        val cfg = config() ?: return SagaResult.Err(noConfig)
        return when (val r = userMan.statusLocal(cfg, UserManConfig())) {
            is AppResult.Success -> SagaResult.Ok(UserManPlanner.blockingChecks(r.data.checks).map { it.key })
            is AppResult.Error -> SagaResult.Err(r.error.toSaga())
            else -> SagaResult.Err(SagaError("ERR_UNEXPECTED", "Unexpected loading state", true))
        }
    }

    override suspend fun createUsersBatchLocal(
        vouchers: List<StagedVoucher>, profileName: String, comment: String, limits: UserLimits
    ): List<Pair<StagedVoucher, CreateOutcome>> {
        if (vouchers.isEmpty()) return emptyList()
        val cfg = config() ?: return vouchers.map { it to CreateOutcome.Fatal(noConfig) }
        val result = userMan.withLocalDialect(cfg, RouterOpKind.BULK) { api, d ->
            val before = d.readInventory(api)
            if (d.listProfiles(api).none { it.name.equals(profileName, true) } ||
                d.listPackages(api).none { it.name.equals(profileName, true) }
            ) throw IllegalArgumentException("User Manager profile/package '$profileName' was not found on RouterOS")

            val outcomes = LinkedHashMap<String, CreateOutcome>()
            val requests = ArrayList<UmUserCreateRequest>()
            for (voucher in vouchers) {
                val existing = before.users.firstOrNull { it.name.equals(voucher.username, true) }
                if (existing != null) {
                    val identityMatches = existing.password == voucher.password &&
                        existing.comment.orEmpty().trim() == comment.trim() && !existing.disabled
                    if (!identityMatches) {
                        outcomes[voucher.username] = CreateOutcome.AlreadyExists
                        continue
                    }
                    val assigned = if (d.generation == UmGeneration.V6) {
                        existing.packageName.equals(profileName, true) ||
                            before.assignments?.byUser?.get(voucher.username.lowercase()).orEmpty()
                                .any { it.profile.equals(profileName, true) }
                    } else {
                        val last = before.assignments?.byUser?.get(voucher.username.lowercase()).orEmpty().lastOrNull()
                        last != null && last.profile.equals(profileName, true) &&
                            (last.rawState.isNullOrBlank() || last.rawState.lowercase() in setOf("running", "running-active", "waiting"))
                    }
                    if (assigned) outcomes[voucher.username] = CreateOutcome.Created
                    else requests += UmUserCreateRequest(voucher.username, voucher.password, comment, profileName, false)
                } else {
                    requests += UmUserCreateRequest(voucher.username, voucher.password, comment, profileName, false)
                }
            }

            var commandErrors: Map<String, String> = emptyMap()
            var batchError: String? = null
            if (requests.isNotEmpty()) {
                try {
                    commandErrors = d.createUsersBulk(api, requests, before)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    batchError = e.message ?: e.javaClass.simpleName
                }
            }

            // قراءة تأكيد واحدة بعد كل أوامر الدفعة؛ لا findUser ولا إعادة تحميل لكل حساب.
            val after = d.readInventory(api)
            val afterUsers = after.users.associateBy { it.name.lowercase() }
            for (voucher in vouchers) {
                if (outcomes[voucher.username] is CreateOutcome.AlreadyExists ||
                    outcomes[voucher.username] is CreateOutcome.Created
                ) continue
                val actual = afterUsers[voucher.username.lowercase()]
                val rows = after.assignments?.byUser?.get(voucher.username.lowercase()).orEmpty()
                val hasAssignment = if (d.generation == UmGeneration.V7) {
                    val last = rows.lastOrNull()
                    last != null && last.profile.equals(profileName, true) &&
                        (last.rawState.isNullOrBlank() || last.rawState.lowercase() in setOf("running", "running-active", "waiting"))
                } else rows.any { it.profile.equals(profileName, true) }
                val profileConfirmed = actual != null && (
                    (d.generation == UmGeneration.V6 && actual.packageName.equals(profileName, true)) ||
                        (after.assignments?.complete == true && hasAssignment)
                    )
                val verified = actual != null && actual.password == voucher.password &&
                    actual.comment.orEmpty().trim() == comment.trim() && !actual.disabled && profileConfirmed
                val commandError = commandErrors[voucher.username]
                outcomes[voucher.username] = when {
                    verified -> CreateOutcome.Created
                    actual != null && (actual.password != voucher.password ||
                        actual.comment.orEmpty().trim() != comment.trim() || actual.disabled) -> CreateOutcome.AlreadyExists
                    commandError != null && actual != null -> CreateOutcome.Transient(SagaError("ERR_UM_BATCH_ASSIGN", commandError.take(160), true))
                    commandError != null -> CreateOutcome.Rejected(commandError.take(160))
                    batchError != null -> CreateOutcome.Transient(SagaError("ERR_UM_BATCH_WRITE", batchError, true))
                    else -> CreateOutcome.Transient(SagaError("ERR_UM_BATCH_VERIFY", "RouterOS did not confirm the account and profile after the batch", true))
                }
            }
            vouchers.map { it to (outcomes[it.username] ?: CreateOutcome.Transient(SagaError("ERR_UM_BATCH_VERIFY", "No verified result", true))) }
        }
        return when (result) {
            is AppResult.Success -> result.data
            is AppResult.Error -> vouchers.map { it to CreateOutcome.Transient(result.error.toSaga()) }
            else -> vouchers.map { it to CreateOutcome.Transient(SagaError("ERR_UNEXPECTED", "Unexpected loading state", true)) }
        }
    }

    override suspend fun verifyGeneratedUsersLocal(
        expected: Map<String, String>, profileName: String, comment: String
    ): SagaResult<Map<String, String>> {
        val cfg = config() ?: return SagaResult.Err(noConfig)
        return when (val r = userMan.withLocalDialect(cfg, RouterOpKind.BULK) { api, d ->
            val inventory = d.readInventory(api)
            val users = inventory.users.associateBy { it.name.lowercase() }
            buildMap {
                expected.forEach { (name, password) ->
                    val user = users[name.lowercase()]
                    val rows = inventory.assignments?.byUser?.get(name.lowercase()).orEmpty()
                    val assigned = if (d.generation == UmGeneration.V7) {
                        val last = rows.lastOrNull()
                        last != null && last.profile.equals(profileName, true) &&
                            (last.rawState.isNullOrBlank() || last.rawState.lowercase() in setOf("running", "running-active", "waiting"))
                    } else rows.any { it.profile.equals(profileName, true) }
                    when {
                        user == null -> put(name, "missing")
                        user.password.isNullOrBlank() || user.password != password ||
                            user.comment.orEmpty().trim() != comment.trim() -> put(name, "username_taken")
                        user.disabled -> put(name, "disabled")
                        d.generation == UmGeneration.V6 && user.packageName.equals(profileName, true) -> Unit
                        inventory.assignments?.complete != true -> put(name, "profile=unverified")
                        assigned -> Unit
                        else -> put(name, "profile=none")
                    }
                }
            }
        }) {
            is AppResult.Success -> SagaResult.Ok(r.data)
            is AppResult.Error -> SagaResult.Err(r.error.toSaga())
            else -> SagaResult.Err(SagaError("ERR_UNEXPECTED", "Unexpected loading state", true))
        }
    }

    override suspend fun verifyUsersLocal(usernames: Collection<String>, profileName: String): SagaResult<Map<String, String>> {
        val cfg = config() ?: return SagaResult.Err(noConfig)
        return when (val r = userMan.withLocalDialect(cfg, RouterOpKind.BULK) { api, d ->
            val inventory = d.readInventory(api)
            val users = inventory.users.associateBy { it.name.lowercase() }
            buildMap {
                usernames.forEach { name ->
                    val user = users[name.lowercase()]
                    val assigned = inventory.assignments?.byUser?.get(name.lowercase()).orEmpty().any { it.profile.equals(profileName, true) }
                    when {
                        user == null -> put(name, "missing")
                        user.disabled -> put(name, "disabled")
                        d.generation == UmGeneration.V6 && user.packageName.equals(profileName, true) -> Unit
                        inventory.assignments?.complete != true -> put(name, "profile=unverified")
                        assigned -> Unit
                        else -> put(name, "profile=none")
                    }
                }
            }
        }) {
            is AppResult.Success -> SagaResult.Ok(r.data)
            is AppResult.Error -> SagaResult.Err(r.error.toSaga())
            else -> SagaResult.Err(SagaError("ERR_UNEXPECTED", "Unexpected loading state", true))
        }
    }

    override suspend fun credentialMismatchesLocal(expected: Map<String, String>, comment: String): SagaResult<Set<String>> {
        val cfg = config() ?: return SagaResult.Err(noConfig)
        return when (val r = userMan.withLocalDialect(cfg, RouterOpKind.BULK) { api, d ->
            val users = d.readInventory(api).users.associateBy { it.name.lowercase() }
            expected.filter { (name, password) ->
                val user = users[name.lowercase()] ?: return@filter false
                user.comment.orEmpty().trim() != comment.trim() ||
                    (!user.password.isNullOrBlank() && user.password != password)
            }.keys
        }) {
            is AppResult.Success -> SagaResult.Ok(r.data)
            is AppResult.Error -> SagaResult.Err(r.error.toSaga())
            else -> SagaResult.Err(SagaError("ERR_UNEXPECTED", "Unexpected loading state", true))
        }
    }

    override suspend fun deleteUsersLocal(usernames: Collection<String>): SagaResult<Int> {
        val cfg = config() ?: return SagaResult.Err(noConfig)
        return when (val r = userMan.withLocalDialect(cfg, RouterOpKind.BULK) { api, d ->
            val inventory = d.readInventory(api)
            val wanted = usernames.map { it.lowercase() }.toHashSet()
            val selected = inventory.users.filter { it.name.lowercase() in wanted }
            if (selected.isNotEmpty()) {
                val assignments = inventory.assignments
                    ?: throw IllegalStateException("Profile-assignment inventory unavailable; refusing rollback deletion")
                if (!assignments.complete) throw IllegalStateException("Profile-assignment inventory incomplete; refusing rollback deletion")
                d.deleteUsersBulk(api, selected, assignments)
            }
            val remaining = d.listUserNames(api).mapTo(HashSet()) { it.first.lowercase() }
            val stillThere = wanted.intersect(remaining)
            if (stillThere.isNotEmpty()) throw IllegalStateException("Rollback could not verify deletion for: ${stillThere.joinToString()}")
            selected.size
        }) {
            is AppResult.Success -> SagaResult.Ok(r.data)
            is AppResult.Error -> SagaResult.Err(r.error.toSaga())
            else -> SagaResult.Err(SagaError("ERR_UNEXPECTED", "Unexpected loading state", true))
        }
    }


    override suspend fun usernamesWithComment(tag: String): SagaResult<Set<String>> {
        val cfg = config() ?: return SagaResult.Err(noConfig)
        return when (val r = userMan.getUsernamesWithComments(cfg)) {
            is AppResult.Success -> SagaResult.Ok(r.data.filter { RouterTags.matches(it.second, tag) }.map { it.first.lowercase() }.toSet())
            is AppResult.Error -> SagaResult.Err(r.error.toSaga())
            else -> SagaResult.Err(SagaError("ERR_UNEXPECTED", "Unexpected loading state", true))
        }
    }

    override suspend fun profileSettings(profileName: String): SagaResult<RouterProfileSettings?> {
        val cfg = config() ?: return SagaResult.Err(noConfig)
        return when (val r = userMan.getProfileSettings(cfg, profileName)) {
            is AppResult.Success -> SagaResult.Ok(r.data)
            is AppResult.Error -> SagaResult.Err(r.error.toSaga())
            else -> SagaResult.Err(SagaError("ERR_UNEXPECTED", "Unexpected loading state", true))
        }
    }

    /**
     * إنشاء مستخدم في UserMan وإسناد الباقة [profileName] له. حدود الوقت والبيانات والسرعة تأتي من الباقة نفسها،
     * لذلك [limits] لا تُرسل للراوتر مع المستخدم.
     */
    override suspend fun createUser(username: String, password: String, profileName: String, comment: String, limits: UserLimits): CreateOutcome {
        val cfg = config() ?: return CreateOutcome.Fatal(noConfig)
        return userMan.createUserClassified(cfg, username, password, comment, profileName.ifBlank { null }, disabled = false)
    }

    override suspend fun verifyUsers(usernames: Collection<String>, profileName: String): SagaResult<Map<String, String>> {
        val cfg = config() ?: return SagaResult.Err(noConfig)
        if (usernames.isEmpty()) return SagaResult.Ok(emptyMap())
        return when (val r = userMan.verifyCreatedUsers(cfg, usernames, profileName)) {
            is AppResult.Success -> SagaResult.Ok(r.data)
            is AppResult.Error -> SagaResult.Err(r.error.toSaga())
            else -> SagaResult.Err(SagaError("ERR_UNEXPECTED", "Unexpected loading state", true))
        }
    }

    override suspend fun credentialMismatches(expected: Map<String, String>, comment: String): SagaResult<Set<String>> {
        val cfg = config() ?: return SagaResult.Err(noConfig)
        if (expected.isEmpty()) return SagaResult.Ok(emptySet())
        return when (val r = userMan.credentialMismatches(cfg, expected, comment)) {
            is AppResult.Success -> SagaResult.Ok(r.data)
            is AppResult.Error -> SagaResult.Err(r.error.toSaga())
            else -> SagaResult.Err(SagaError("ERR_UNEXPECTED", "Unexpected loading state", true))
        }
    }

    override suspend fun failedReadinessChecks(): SagaResult<List<String>> {
        val cfg = config() ?: return SagaResult.Err(noConfig)
        return when (val r = userMan.status(cfg)) {
            is AppResult.Success -> SagaResult.Ok(UserManPlanner.blockingChecks(r.data.checks).map { it.key })
            is AppResult.Error -> SagaResult.Err(r.error.toSaga())
            else -> SagaResult.Err(SagaError("ERR_UNEXPECTED", "Unexpected loading state", true))
        }
    }

    override suspend fun deleteUsers(usernames: Collection<String>): SagaResult<Int> {
        val cfg = config() ?: return SagaResult.Err(noConfig)
        return when (val r = userMan.deleteByUsernames(cfg, usernames)) {
            is AppResult.Success -> SagaResult.Ok(r.data)
            is AppResult.Error -> SagaResult.Err(r.error.toSaga())
            else -> SagaResult.Err(SagaError("ERR_UNEXPECTED", "Unexpected loading state", true))
        }
    }

    override suspend fun deleteByComment(tag: String): SagaResult<Int> {
        val cfg = config() ?: return SagaResult.Err(noConfig)
        return when (val r = userMan.deleteByComment(cfg, tag)) {
            is AppResult.Success -> SagaResult.Ok(r.data)
            is AppResult.Error -> SagaResult.Err(r.error.toSaga())
            else -> SagaResult.Err(SagaError("ERR_UNEXPECTED", "Unexpected loading state", true))
        }
    }
}
