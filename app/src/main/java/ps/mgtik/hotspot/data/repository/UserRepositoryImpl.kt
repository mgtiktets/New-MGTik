package ps.mgtik.hotspot.data.repository

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import ps.mgtik.hotspot.core.network.RouterOpKind
import ps.mgtik.hotspot.core.result.ApiError
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.core.result.map
import ps.mgtik.hotspot.core.util.toSortableIso
import ps.mgtik.hotspot.data.cloud.source.CloudUserDataSource
import ps.mgtik.hotspot.data.local.cache.LocalCacheManager
import ps.mgtik.hotspot.data.local.dao.UserArchiveSnapshotDao
import ps.mgtik.hotspot.data.local.entity.UserArchiveSnapshotEntity
import ps.mgtik.hotspot.data.offline.CommandCodec
import ps.mgtik.hotspot.data.offline.UserArchivePayload
import ps.mgtik.hotspot.data.offline.UserRenewPayload
import ps.mgtik.hotspot.domain.generation.CreateOutcome
import ps.mgtik.hotspot.domain.usecase.UserArchiveFlow
import ps.mgtik.hotspot.domain.usecase.OperationalSettingsResolver
import ps.mgtik.hotspot.domain.usecase.ResolvedUserSettings
import ps.mgtik.hotspot.domain.usecase.UserEditFlow
import ps.mgtik.hotspot.domain.usecase.UserEditRules
import ps.mgtik.hotspot.domain.usecase.UserRenewRules
import ps.mgtik.hotspot.domain.usecase.UserOperationPorts
import ps.mgtik.hotspot.data.userman.UserManSource
import ps.mgtik.hotspot.data.userman.UmUser
import ps.mgtik.hotspot.data.userman.UmGeneration
import ps.mgtik.hotspot.data.userman.UmStartMode
import ps.mgtik.hotspot.domain.model.*
import ps.mgtik.hotspot.domain.repository.*
import ps.mgtik.hotspot.domain.usecase.SystemClassRules
import ps.mgtik.hotspot.domain.usecase.SingleUserRules
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * UserRepositoryImpl - تطبيق مستودع المستخدمين المحدث (§4.12)
 */
@Singleton
class UserRepositoryImpl @Inject constructor(
    private val cloudDataSource: CloudUserDataSource,
    private val userMan: UserManSource,
    private val routerRepository: IRouterRepository,
    private val localCache: LocalCacheManager,
    private val userArchiveDao: UserArchiveSnapshotDao,
    private val offlineRepo: IOfflineCommandRepository,
    private val offlineScheduler: IOfflineScheduler,
    private val auditRepo: IAuditRepository,
    private val routerState: ps.mgtik.hotspot.domain.repository.IRouterStateManager,
    private val subscriptionRepository: ISubscriptionRepository,
    private val authRepository: IAuthRepository,
    private val settingsReader: ps.mgtik.hotspot.data.cloud.source.ProfileSettingsReader,
    private val routerAccounts: ps.mgtik.hotspot.data.subscription.SubscriptionRouterExecutor
) : IUserRepository {

    private val repositoryScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    // مستمع واحد لكل (مالك، حالة): كان كل استدعاء يطلق مستمعاً جديداً لا يتوقف
    private val usersJobs = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.Job>()
    /** تسلسل عمليات إنشاء/حذف حسابات User Manager المحلية على الراوتر. */
    private val localUmMutationMutex = Mutex()

    override fun listManagedUsers(ownerId: String?, status: UserRecordStatus?): Flow<List<LocalUserRecord>> {
        refreshUsersInBackground(ownerId, status)
        return localCache.getManagedUsersFlow(ownerId, status)
    }

    override suspend fun getManagedUserByUsername(username: String): AppResult<LocalUserRecord?> {
        val name = username.trim()
        if (name.isEmpty()) return AppResult.Success(null)
        return try {
            val snap = cloudDataSource.getManagedUserByUsername(name)
            val remote = snap.users.firstOrNull()
            when {
                remote != null -> { localCache.saveManagedUsers(listOf(remote)); AppResult.Success(remote) }
                // لقطة كاش الـ SDK الفارغة (دون اتصال) لا تُثبت غياب السجل: نرجع لما في Room
                snap.fromCache -> AppResult.Success(localCache.getUserByRouterUsername(name))
                else -> AppResult.Success(null)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            // تعذّر الخادم: آخر نسخة محلية إن وُجدت، وإلا خطأ صريح (لا نعرض «غير مُدار» كذباً)
            val local = try { localCache.getUserByRouterUsername(name) } catch (inner: Exception) { null }
            if (local != null) AppResult.Success(local) else AppResult.Error(ps.mgtik.hotspot.core.result.ApiError.mapThrowable(e))
        }
    }

    private fun refreshUsersInBackground(ownerId: String?, status: UserRecordStatus?) {
        val key = "${ownerId.orEmpty()}|${status?.name.orEmpty()}"
        usersJobs.remove(key)?.cancel()
        usersJobs[key] = repositoryScope.launch {
            try {
                cloudDataSource.getManagedUsersSnapshots(ownerId, status).collect { snap ->
                    localCache.syncManagedUsers(
                        users = snap.users,
                        presentIds = snap.presentIds,
                        fullScope = ownerId == null && status == null,
                        serverConfirmed = !snap.fromCache
                    )
                }
            } catch (e: Exception) {
                auditRepo.logAction("SYNC_ERROR", "Failed to refresh users: ${e.message}", LogSeverity.ERROR)
            }
        }
    }

    // مستمع واحد لسجلات الاكتشاف المفتوحة (NULL وMISSING) يكتب في Room؛ القوائم تُقرأ من Room فتعمل دون اتصال.
    @Volatile private var discoveryJob: kotlinx.coroutines.Job? = null

    private fun ensureDiscoveryObserver() {
        if (discoveryJob?.isActive == true) return
        discoveryJob = repositoryScope.launch {
            try {
                cloudDataSource.getOpenDiscoverySnapshots().collect { snap ->
                    localCache.syncDiscovery(snap.records, serverConfirmed = !snap.fromCache)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                auditRepo.logAction("SYNC_ERROR", "Failed to refresh discovery records: ${e.message}", LogSeverity.ERROR)
            }
        }
    }

    override fun listNullUsers(): Flow<List<DiscoveryRecord>> {
        ensureDiscoveryObserver()
        return localCache.getOpenDiscoveryFlow(DiscoveryType.NULL)
    }

    override fun listMissingUsers(): Flow<List<DiscoveryRecord>> {
        ensureDiscoveryObserver()
        return localCache.getOpenDiscoveryFlow(DiscoveryType.MISSING)
    }

    /**
     * صفحة من الأرشيف المحلي (Room) مرتَّبة من الأحدث، بمؤشّر "archivedAt|archiveId". لا اتصال بالسحابة: يعمل دون إنترنت.
     * nextCursor = null حين لا صفحات بعدها.
     */
    override suspend fun getArchivedUsersPage(pageSize: Int, cursor: String?): AppResult<ArchivedUsersPage> = try {
        val limit = pageSize.coerceAtLeast(1)
        val sep = cursor?.indexOf('|') ?: -1
        val cursorAt = if (cursor != null && sep > 0) cursor.substring(0, sep).toLongOrNull() else null
        val rows = if (cursorAt != null) {
            userArchiveDao.pageAfter(cursorAt, cursor!!.substring(sep + 1), limit + 1)
        } else {
            userArchiveDao.firstPage(limit + 1)
        }
        val page = rows.take(limit)
        val next = if (rows.size > limit) page.last().let { "${it.archivedAt}|${it.archiveId}" } else null
        AppResult.Success(ArchivedUsersPage(page.map { it.toDomain() }, next))
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        AppResult.Error(ApiError.mapThrowable(e))
    }

    override suspend fun countArchivedUsers(): AppResult<Long> = try {
        AppResult.Success(userArchiveDao.countFinalized())
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        AppResult.Error(ApiError.mapThrowable(e))
    }

    private companion object {
        const val QUEUE_PRECHECK_TIMEOUT_MS = 5_000L
    }

    private suspend fun queueCommand(type: OfflineCommandType, payload: String, key: String) {
        val command = OfflineCommand(type = type, payloadJson = payload, idempotencyKey = key)
        offlineRepo.addCommand(command)
        offlineScheduler.scheduleSync()
        auditRepo.logAction("QUEUE_COMMAND", "Command ${type.name} queued for sync", LogSeverity.INFO)
    }

    override suspend fun enableUser(recordUuid: String, idempotencyKey: String, skipQueue: Boolean): AppResult<Unit> =
        setUserEnabled(recordUuid, idempotencyKey, skipQueue, enabled = true)

    override suspend fun disableUser(recordUuid: String, idempotencyKey: String, skipQueue: Boolean): AppResult<Unit> =
        setUserEnabled(recordUuid, idempotencyKey, skipQueue, enabled = false)

    /**
     * حسابات router-local تُعدَّل مباشرة على RouterOS وتُحدَّث Room فقط؛ لا طابور سحابي ولا Firestore.
     * بقية الحسابات تحتفظ بمسارها الإداري الحالي: الراوتر أولاً ثم سجل السحابة، مع فصل فشل قطع الجلسة.
     */
    private suspend fun setUserEnabled(
        recordUuid: String,
        idempotencyKey: String,
        skipQueue: Boolean,
        enabled: Boolean
    ): AppResult<Unit> {
        val action = if (enabled) "ENABLE_USER" else "DISABLE_USER"
        subscriptionManagedError(recordUuid)?.let { return it }
        auditRepo.logAction(action, "${if (enabled) "Enabling" else "Disabling"} user record: $recordUuid", LogSeverity.INFO)
        val record = localCache.getUserByUuid(recordUuid)
        if (record != null && record.ownerId == "router-local") {
            val config = routerState.status.value.config.takeIf { it.host.isNotBlank() }
                ?: return AppResult.Error(ApiError.routerNotConfigured())
            when (val routerResult = userMan.enforceDisabledState(config, record.routerUsername, disabled = !enabled)) {
                is AppResult.Error -> return routerResult
                is AppResult.Loading -> return AppResult.Error(ApiError.unknownError("Unexpected loading state"))
                is AppResult.Success -> if (!routerResult.data) {
                    return AppResult.Error(ApiError(UserEditRules.ERR_MISSING_ON_ROUTER, "User ${record.routerUsername} is not on the router"))
                }
            }
            if (!enabled) {
                val cut = routerRepository.disconnectUserSessions(config, record.routerUsername)
                if (cut is AppResult.Error) return AppResult.Error(ApiError(
                    UserEditRules.ERR_SESSION_DISCONNECT_FAILED,
                    "Account disabled but its session could not be disconnected: ${cut.error.message}",
                    retryable = true
                ))
            }
            val now = java.util.Date(System.currentTimeMillis()).toSortableIso()
            localCache.saveManagedUsers(listOf(record.copy(
                status = if (enabled) UserRecordStatus.ACTIVE else UserRecordStatus.DISABLED,
                syncStatus = UserSyncStatus.SYNCED,
                lastAction = action,
                lastActionResult = "SUCCESS",
                lastActionAt = now,
                updatedAt = now
            )))
            auditRepo.logAction(action, "Updated local User Manager account ${record.routerUsername} on RouterOS only", LogSeverity.INFO)
            return AppResult.Success(Unit)
        }
        if (!skipQueue) {
            queueCommand(if (enabled) OfflineCommandType.ENABLE_USER else OfflineCommandType.DISABLE_USER, recordUuid, idempotencyKey)
            return AppResult.Success(Unit)
        }

        val managedRecord = record
            ?: return AppResult.Error(ApiError("USER_NOT_FOUND", "User record not found in local cache"))
        val config = routerState.status.value.config.takeIf { it.host.isNotBlank() }
            ?: return AppResult.Error(ApiError("NO_CONFIG", "Router connection is not configured"))

        when (val routerResult = userMan.enforceDisabledState(config, managedRecord.routerUsername, disabled = !enabled)) {
            is AppResult.Error -> return routerResult
            is AppResult.Loading -> return AppResult.Error(ApiError.unknownError("Unexpected loading state"))
            is AppResult.Success -> if (!routerResult.data) {
                return AppResult.Error(ApiError(UserEditRules.ERR_MISSING_ON_ROUTER, "User ${managedRecord.routerUsername} is not on the router"))
            }
        }

        val newStatus = if (enabled) UserRecordStatus.ACTIVE else UserRecordStatus.DISABLED
        val cloudResult = cloudDataSource.updateUserStatus(recordUuid, newStatus, UserSyncStatus.SYNCED, action)
        if (cloudResult is AppResult.Success) {
            localCache.saveManagedUsers(
                listOf(managedRecord.copy(status = newStatus, syncStatus = UserSyncStatus.SYNCED, lastAction = action))
            )
        }
        // التعطيل: حالة الحساب سُجِّلت أعلاه (نتيجة مستقلة)، ثم قطع الجلسات الحيّة على NAS والتحقق منه.
        // فشل القطع لا يُعرض نجاحاً: يُعاد خطأ قابل للإعادة (إعادة التنفيذ آمنة: التعطيل والقطع idempotent)
        if (!enabled) {
            val cut = routerRepository.disconnectUserSessions(config, managedRecord.routerUsername)
            if (cut is AppResult.Error) {
                auditRepo.logAction(action, "Account disabled but session disconnect failed for ${managedRecord.routerUsername}: ${cut.error.code}", LogSeverity.ERROR)
                return AppResult.Error(ApiError(UserEditRules.ERR_SESSION_DISCONNECT_FAILED, "Account disabled but its session could not be disconnected: ${cut.error.message}", retryable = true))
            }
            auditRepo.logAction(action, "Sessions of ${managedRecord.routerUsername} disconnected: ${(cut as? AppResult.Success)?.data}", LogSeverity.INFO)
        }
        return cloudResult
    }

    // ---------------------------------------------------------------------------------------------------------
    // الأرشفة والتعديل: المنطق (الترتيب والتحقق) في UserArchiveFlow/UserEditFlow؛ هنا التنفيذ الفعلي والطابور فقط.
    // ---------------------------------------------------------------------------------------------------------

    private val operationPorts = object : UserOperationPorts {
        override suspend fun lookup(recordUuid: String): AppResult<UserRecordLookup> =
            when (val cloud = cloudDataSource.lookupRecord(recordUuid)) {
                // السجل غائب عن السحابة (تأكيد صريح) ولدينا لقطة أرشفة محلية له (مؤكَّدة أو قيد الإنهاء) = أُرشف سابقاً
                is AppResult.Success ->
                    if (cloud.data is UserRecordLookup.NotFound && userArchiveDao.get(recordUuid) != null)
                        AppResult.Success(UserRecordLookup.AlreadyArchived)
                    else cloud
                // السحابة غير متاحة: نكمل من الكاش المحلي إن وُجد السجل فيه؛ وإلا لقطة أرشفة **مؤكَّدة** تعني أنه أُرشف سابقاً
                // (غير المؤكَّدة لا تثبت شيئاً دون السحابة)؛ وإلا نُعيد الخطأ كما هو (قابل للإعادة)
                else -> localCache.getUserByUuid(recordUuid)?.let { AppResult.Success(UserRecordLookup.Found(it)) }
                    ?: userArchiveDao.get(recordUuid)?.takeIf { it.finalized }?.let { AppResult.Success(UserRecordLookup.AlreadyArchived) }
                    ?: (cloud as? AppResult.Error) ?: AppResult.Error(ApiError.unknownError("Unexpected loading state"))
            }

        override suspend fun captureUsage(record: LocalUserRecord): ArchiveUsage {
            val live: RouterUserSnapshot? = try {
                routerConfigOrNull()?.let { config ->
                    (userMan.getUserSnapshotShared(config, record.routerUsername, true) as? AppResult.Success)?.data
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                null // جهد أقصى: لا تُفشل قراءة الاستهلاك الأرشفة
            }
            if (live != null) return ArchiveUsage(live.copy(password = null), System.currentTimeMillis(), ArchiveUsageSource.LIVE)
            // الراوتر غير متاح أو الحساب غائب عنه: آخر قراءة محفوظة محلياً إن وُجدت
            val cached = try {
                localCache.getRouterSnapshot(record.recordUuid)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            return cached?.let { (snap, readAt) -> ArchiveUsage(snap.copy(password = null), readAt, ArchiveUsageSource.CACHED) }
                ?: ArchiveUsage.UNAVAILABLE
        }

        override suspend fun saveArchiveSnapshot(
            record: LocalUserRecord, reason: String, archivedBy: String?, routerState: RouterDisableState, usage: ArchiveUsage
        ): AppResult<Unit> = try {
            // اسم المالك وقت الأرشفة (جهد أقصى: تعذّره لا يمنع الأرشفة؛ تُعرض الواجهة المعرّف أو الاسم الحالي)
            val ownerName = (cloudDataSource.getOwnerName(record.ownerId) as? AppResult.Success)?.data
            userArchiveDao.upsert(
                UserArchiveSnapshotEntity.create(
                    record = record,
                    ownerName = ownerName,
                    reason = reason,
                    archivedBy = archivedBy,
                    archivedAt = System.currentTimeMillis(),
                    routerState = routerState,
                    routerHost = this@UserRepositoryImpl.routerState.status.value.config.host,
                    usage = usage,
                    finalized = false
                )
            )
            AppResult.Success(Unit)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            AppResult.Error(ApiError.mapThrowable(e))
        }

        override suspend fun disableOnRouter(routerUsername: String): AppResult<RouterDisableState> {
            val config = routerState.status.value.config.takeIf { it.host.isNotBlank() }
                ?: return AppResult.Error(ApiError.routerNotConfigured())
            return userMan.disableAndVerify(config, routerUsername)
        }

        override suspend fun disconnectSessions(routerUsername: String): AppResult<DisconnectOutcome> {
            val config = routerState.status.value.config.takeIf { it.host.isNotBlank() }
                ?: return AppResult.Error(ApiError.routerNotConfigured())
            return routerRepository.disconnectUserSessions(config, routerUsername)
        }

        // لا وثيقة أرشيف في السحابة: اللقطة محلية (saveArchiveSnapshot)، والسحابة تفقد السجل النشط فقط
        override suspend fun commitArchive(
            record: LocalUserRecord, reason: String, archivedBy: String?, routerState: RouterDisableState
        ): AppResult<Unit> = cloudDataSource.removeArchivedUserRecord(record.recordUuid)

        override suspend fun commitEdit(request: UserEditRequest): AppResult<LocalUserRecord> =
            cloudDataSource.editUserRecord(request)

        override suspend fun recordDisabledWithoutArchive(record: LocalUserRecord) {
            cloudDataSource.updateUserStatus(record.recordUuid, UserRecordStatus.DISABLED, UserSyncStatus.SYNCED, "ARCHIVE_USER")
            localCache.saveManagedUsers(listOf(record.copy(status = UserRecordStatus.DISABLED, lastAction = "ARCHIVE_USER")))
        }

        override suspend fun onArchived(recordUuid: String) {
            // تأكيد اللقطة المحلية: من هنا فقط تظهر في قائمة الأرشيف. فشلها يُعاد بأمان (إعادة التنفيذ تجد AlreadyArchived)
            userArchiveDao.markFinalized(recordUuid)
            localCache.removeManagedUser(recordUuid)
            // سجل MISSING لهذا المستخدم أُغلق في معاملة الإزالة نفسها؛ نُغلقه محلياً فوراً
            localCache.removeDiscovery(cloudDataSource.discoveryIdFor("missing", recordUuid))
        }

        override suspend fun onEdited(record: LocalUserRecord) = localCache.saveManagedUsers(listOf(record))

        override suspend fun currentAdminId(): String? =
            authRepository.getCurrentUser()?.uid?.takeIf { it.isNotBlank() }
    }

    private val archiveFlow by lazy { UserArchiveFlow(operationPorts, auditRepo) }
    private val editFlow by lazy { UserEditFlow(operationPorts, auditRepo) }

    /** (النوع، معرّف السجل) الذي يستهدفه أمر أرشفة/تعديل، أو null لغيرهما أو لحمولة تالفة. */
    private fun targetOf(cmd: OfflineCommand): Pair<UserPendingKind, String>? = try {
        when (cmd.type) {
            OfflineCommandType.ARCHIVE_USER -> UserPendingKind.ARCHIVE to CommandCodec.decode<UserArchivePayload>(cmd.payloadJson).recordUuid
            OfflineCommandType.EDIT_USER -> UserPendingKind.EDIT to CommandCodec.decode<UserEditRequest>(cmd.payloadJson).recordUuid
            OfflineCommandType.DELETE_USER_FROM_ROUTER -> UserPendingKind.DELETE_FROM_ROUTER to cmd.payloadJson
            OfflineCommandType.RE_EXPORT_USER -> UserPendingKind.REEXPORT to cmd.payloadJson
            OfflineCommandType.RENEW_USER_PACKAGE -> UserPendingKind.RENEW to renewPayloadOf(cmd.payloadJson).recordUuid
            else -> null
        }
    } catch (e: kotlinx.serialization.SerializationException) {
        null
    }

    /** حمولة أمر التجديد: JSON حالياً، وrecordUuid خام في الأوامر المخزَّنة قبل دعم اختيار الباقة (= الباقة الحالية). */
    private fun renewPayloadOf(payload: String): UserRenewPayload =
        try { CommandCodec.decode<UserRenewPayload>(payload) } catch (e: kotlinx.serialization.SerializationException) { UserRenewPayload(payload) }

    /** نوع أمر أرشفة/تعديل/تجديد حيّ (لم يستنفد محاولاته) في الطابور لهذا السجل، أو null. */
    private suspend fun livePendingKindFor(recordUuid: String): UserPendingKind? =
        offlineRepo.getRunnableCommands(MAX_COMMAND_ATTEMPTS)
            .mapNotNull { targetOf(it) }
            .firstOrNull { it.second == recordUuid }
            ?.first

    override fun observePendingOperations(): Flow<Map<String, UserPendingOperation>> =
        offlineRepo.getPendingCommands().map { commands ->
            val out = LinkedHashMap<String, UserPendingOperation>()
            for (cmd in commands) {
                val (kind, uuid) = targetOf(cmd) ?: continue
                out[uuid] = UserPendingOperation(kind, failed = cmd.isDead, lastError = cmd.lastError)
            }
            out
        }

    override suspend fun archiveUser(recordUuid: String, reason: String, idempotencyKey: String, skipQueue: Boolean): AppResult<UserOperationOutcome> {
        val cleanReason = reason.trim()
        subscriptionManagedError(recordUuid)?.let { return it }
        if (localCache.getUserByUuid(recordUuid)?.ownerId == "router-local") {
            return AppResult.Error(ApiError("ERR_UM_LOCAL_ARCHIVE", "Local User Manager accounts are not archived through Firestore. Use the User Manager cleanup workflow for router-local removal."))
        }
        if (cleanReason.isEmpty()) {
            return AppResult.Error(ApiError.validationError("Archive reason is required"))
        }
        auditRepo.logAction("ARCHIVE_USER", "Archiving user: $recordUuid, Reason: $cleanReason", LogSeverity.WARNING)
        if (skipQueue) {
            return archiveFlow.run(recordUuid, cleanReason).map { UserOperationOutcome.COMPLETED }
        }
        // لا ننجز شيئاً هنا: الأمر يُسجَّل Pending ويبقى كذلك حتى يؤكد المنفّذ تعطيل الراوتر والأرشفة السحابية.
        livePendingKindFor(recordUuid)?.let { existing ->
            // ضغط مكرر على الأرشفة نفسها = الأمر القائم نفسه (لا أمر ثانٍ)؛ وتعديل معلّق يمنع الأرشفة حتى يُحسم
            return if (existing == UserPendingKind.ARCHIVE) AppResult.Success(UserOperationOutcome.QUEUED)
            else AppResult.Error(ApiError(UserEditRules.ERR_OPERATION_PENDING, "Another operation is pending for this user"))
        }
        queueCommand(OfflineCommandType.ARCHIVE_USER, CommandCodec.encode(UserArchivePayload(recordUuid, cleanReason)), idempotencyKey)
        return AppResult.Success(UserOperationOutcome.QUEUED)
    }

    override suspend fun editUser(request: UserEditRequest, idempotencyKey: String, skipQueue: Boolean): AppResult<UserOperationOutcome> {
        subscriptionManagedError(request.recordUuid)?.let { return it }
        if (localCache.getUserByUuid(request.recordUuid)?.ownerId == "router-local") {
            return AppResult.Error(ApiError("ERR_UM_LOCAL_EDIT", "A router-local User Manager account cannot be edited through the cloud-managed owner editor. Use User Manager router operations instead."))
        }
        auditRepo.logAction("EDIT_USER", "Editing user: ${request.recordUuid}", LogSeverity.INFO)
        if (skipQueue) {
            return editFlow.run(request).map { UserOperationOutcome.COMPLETED }
        }
        // تحقق مسبق على السجل المعروض كي لا يُقبل في الطابور ما سيُرفض حتماً (لا تغيير، قيد غير صالح، مالك مقفل)
        val current = localCache.getUserByUuid(request.recordUuid)
            ?: return AppResult.Error(ApiError("USER_NOT_FOUND", "User record not found in local cache"))
        UserEditRules.plan(current, request).let { if (it is AppResult.Error) return it }
        if (livePendingKindFor(request.recordUuid) != null) {
            return AppResult.Error(ApiError(UserEditRules.ERR_OPERATION_PENDING, "Another operation is pending for this user"))
        }
        queueCommand(OfflineCommandType.EDIT_USER, CommandCodec.encode(request), idempotencyKey)
        return AppResult.Success(UserOperationOutcome.QUEUED)
    }

    // ---------------------------------------------------------------------------------------------------------
    // إنشاء مستخدم عادي فردي من S16 (بلا دفعة)
    // ---------------------------------------------------------------------------------------------------------

    // يسلسل الإنشاءات داخل التطبيق: يمنع سباقاً بين فحص اسم الدخول وكتابة السجل لإنشاءين متزامنين
    private val createMutex = Mutex()

    override suspend fun resolveAdminOwner(): AppResult<OwnerAccount> =
        when (val r = cloudDataSource.readOwnersForResolution()) {
            is AppResult.Success -> when (val a = SingleUserRules.resolveAdminOwner(r.data)) {
                is SingleUserRules.AdminOwner.Found -> AppResult.Success(a.owner)
                is SingleUserRules.AdminOwner.Error -> AppResult.Error(ApiError(a.code, "Default owner '${SingleUserRules.ADMIN_OWNER_KEY}' cannot be resolved (${a.code})"))
            }
            is AppResult.Error -> r
            is AppResult.Loading -> AppResult.Error(ApiError.unknownError("Unexpected loading state"))
        }

    override suspend fun createNormalUser(draft: NewNormalUser, idempotencyKey: String): AppResult<CreatedUser> =
        createMutex.withLock {
            localUmMutationMutex.withLock {
                auditRepo.logAction("CREATE_USER_LOCAL", "Creating local User Manager account ${draft.username}", LogSeverity.INFO)
                SingleUserRules.validateNew(draft)?.let { return@withLock AppResult.Error(ApiError(it, it)) }
                val config = routerConfigOrNull() ?: return@withLock AppResult.Error(ApiError.routerNotConfigured())
                val localRecords = try { localCache.getManagedUsersFlow().first() }
                catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (e: Exception) { return@withLock AppResult.Error(ApiError.mapThrowable(e)) }

                val existingRecord = localRecords.firstOrNull { it.recordUuid == idempotencyKey }
                if (existingRecord != null &&
                    (!existingRecord.routerUsername.equals(draft.username, true) || existingRecord.systemClass != SystemClass.NORMAL)
                ) return@withLock AppResult.Error(ApiError(SingleUserRules.ERR_USERNAME_TAKEN, "Idempotency key belongs to a different local account"))

                val duplicate = localRecords.firstOrNull {
                    it.routerUsername.equals(draft.username, true) && it.recordUuid != idempotencyKey
                }
                if (duplicate != null || userArchiveDao.usernameExists(draft.username)) {
                    return@withLock AppResult.Error(ApiError(SingleUserRules.ERR_USERNAME_TAKEN, "${draft.username} is already reserved locally"))
                }
                if (localRecords.any {
                    it.routerUsername.equals(draft.username, true) && it.systemClass == SystemClass.SUBSCRIPTION
                }) return@withLock AppResult.Error(ApiError(SystemClassRules.ERR_USER_SUBSCRIPTION_MANAGED, "Monthly subscription account is protected"))

                val routerWrite = userMan.withLocalDialect(config, RouterOpKind.BULK) { api, dialect ->
                    val profile = dialect.listProfiles(api).firstOrNull { it.name.equals(draft.routerProfileName, true) }
                        ?: throw IllegalArgumentException("User Manager profile '${draft.routerProfileName}' was not found on RouterOS")
                    val pkg = dialect.listPackages(api).firstOrNull { it.name.equals(draft.routerProfileName, true) }
                        ?: throw IllegalArgumentException("User Manager package '${draft.routerProfileName}' was not found on RouterOS")
                    val profileSettings = ps.mgtik.hotspot.domain.usecase.RouterProfileSettings(
                        downloadKbps = pkg.txKbps, uploadKbps = pkg.rxKbps, sharedUsers = pkg.sharedUsers,
                        uptimeSeconds = pkg.uptimeSeconds, transferBytes = pkg.transferBytes,
                        limitsKnown = true, limitationLinked = !pkg.limitationOrphaned, sharedUnlimited = pkg.sharedUnlimited,
                        startMode = profile.startMode?.let { if (it == UmStartMode.ON_ASSIGN) "assigned" else "first_auth" },
                        validitySeconds = profile.validitySeconds, validityUnlimited = profile.validityUnlimited,
                        validityKnown = true
                    )
                    val before = dialect.findUser(api, draft.username)
                    fun identityMatches(user: UmUser?): Boolean =
                        user != null && user.name.equals(draft.username, true) &&
                            user.password == draft.password &&
                            user.comment.orEmpty().trim() == draft.comment.trim() && !user.disabled
                    suspend fun profileMatches(user: UmUser?): Boolean {
                        if (user == null) return false
                        if (user.packageName?.equals(draft.routerProfileName, ignoreCase = true) == true) return true
                        val links = dialect.allAssignmentRows(api) ?: return false
                        return links.complete && links.byUser[draft.username.lowercase()].orEmpty()
                            .any { it.profile.equals(draft.routerProfileName, true) }
                    }

                    if (before != null && !identityMatches(before)) {
                        CreateOutcome.AlreadyExists to profileSettings
                    } else {
                        if (before == null || !profileMatches(before)) {
                            try {
                                if (before == null) dialect.createUser(api, draft.username, draft.password, draft.comment.trim(), draft.routerProfileName, false)
                                else dialect.activatePackage(api, draft.username, draft.routerProfileName)
                            } catch (e: ps.mgtik.hotspot.core.network.RouterCommandRejected) {
                                val afterReject = dialect.findUser(api, draft.username)
                                if (!identityMatches(afterReject) || !profileMatches(afterReject))
                                    return@withLocalDialect CreateOutcome.Rejected(e.routerMessage.take(160)) to profileSettings
                            }
                        }
                        val verified = dialect.findUser(api, draft.username)
                        if (identityMatches(verified) && profileMatches(verified)) CreateOutcome.Created to profileSettings
                        else CreateOutcome.Transient(ps.mgtik.hotspot.domain.generation.SagaError(
                            "ERR_USER_CREATE_UNVERIFIED", "RouterOS did not confirm the account and profile after creation", true
                        )) to profileSettings
                    }
                }

                val outcomeAndSettings = when (routerWrite) {
                    is AppResult.Success -> routerWrite.data
                    is AppResult.Error -> {
                        // عند ضياع الرد نعيد الاتصال ونفحص الحساب قبل أي محاولة إنشاء أخرى.
                        val ambiguous = routerWrite.error.retryable
                        if (!ambiguous) return@withLock routerWrite
                        val check = userMan.withLocalDialect(config, RouterOpKind.BULK) { api, dialect ->
                            val actual = dialect.findUser(api, draft.username)
                            val links = dialect.allAssignmentRows(api)
                            actual != null && actual.password == draft.password &&
                                actual.comment.orEmpty().trim() == draft.comment.trim() && !actual.disabled &&
                                (actual.packageName?.equals(draft.routerProfileName, ignoreCase = true) == true ||
                                    (links?.complete == true && links.byUser[draft.username.lowercase()].orEmpty()
                                        .any { it.profile.equals(draft.routerProfileName, true) }))
                        }
                        if (check is AppResult.Success && check.data) {
                            val profile = userMan.withLocalDialect(config, RouterOpKind.BULK) { api, dialect ->
                                val p = dialect.listProfiles(api).firstOrNull { it.name.equals(draft.routerProfileName, true) }
                                    ?: throw IllegalArgumentException("User Manager profile was not found")
                                val pkg = dialect.listPackages(api).firstOrNull { it.name.equals(draft.routerProfileName, true) }
                                    ?: throw IllegalArgumentException("User Manager package was not found")
                                ps.mgtik.hotspot.domain.usecase.RouterProfileSettings(
                                    downloadKbps = pkg.txKbps, uploadKbps = pkg.rxKbps, sharedUsers = pkg.sharedUsers,
                                    uptimeSeconds = pkg.uptimeSeconds, transferBytes = pkg.transferBytes,
                                    limitsKnown = true, limitationLinked = !pkg.limitationOrphaned, sharedUnlimited = pkg.sharedUnlimited,
                                    startMode = p.startMode?.let { if (it == UmStartMode.ON_ASSIGN) "assigned" else "first_auth" },
                                    validitySeconds = p.validitySeconds, validityUnlimited = p.validityUnlimited, validityKnown = true
                                )
                            }
                            if (profile is AppResult.Success) CreateOutcome.Created to profile.data
                            else return@withLock when (profile) {
                                is AppResult.Error -> profile
                                else -> AppResult.Error(ApiError.unknownError("Unexpected loading state"))
                            }
                        } else return@withLock routerWrite
                    }
                    is AppResult.Loading -> return@withLock AppResult.Error(ApiError.unknownError("Unexpected loading state"))
                }

                when (val outcome = outcomeAndSettings.first) {
                    is CreateOutcome.AlreadyExists -> return@withLock AppResult.Error(ApiError(SingleUserRules.ERR_USERNAME_TAKEN, "${draft.username} already exists on RouterOS"))
                    is CreateOutcome.Rejected -> return@withLock AppResult.Error(ApiError(ApiError.CODE_ROUTER_REJECTED, outcome.message))
                    is CreateOutcome.Transient -> return@withLock AppResult.Error(ApiError(outcome.error.code, outcome.error.message, retryable = true))
                    is CreateOutcome.Fatal -> return@withLock AppResult.Error(ApiError(outcome.error.code, outcome.error.message))
                    is CreateOutcome.Created -> Unit
                }

                val now = java.util.Date(System.currentTimeMillis()).toSortableIso()
                val settings = outcomeAndSettings.second
                val record = existingRecord ?: LocalUserRecord(
                    recordUuid = idempotencyKey,
                    routerUsername = draft.username,
                    ownerId = "router-local",
                    status = UserRecordStatus.ACTIVE,
                    origin = UserOrigin.GENERATED,
                    syncStatus = UserSyncStatus.SYNCED,
                    lastAction = "CREATE_USER_LOCAL",
                    lastActionResult = "SUCCESS",
                    lastActionAt = now,
                    createdAt = now,
                    updatedAt = now,
                    limitUptimeSeconds = settings.uptimeSeconds,
                    limitTransferBytes = settings.transferBytes,
                    systemClass = SystemClass.NORMAL
                )
                localCache.saveManagedUsers(listOf(record.copy(
                    syncStatus = UserSyncStatus.SYNCED, lastAction = "CREATE_USER_LOCAL",
                    lastActionResult = "SUCCESS", lastActionAt = now, updatedAt = now
                )))
                auditRepo.logAction("CREATE_USER_LOCAL_DONE", "Created local User Manager account ${draft.username}", LogSeverity.INFO)
                AppResult.Success(CreatedUser(record.recordUuid, UserSyncStatus.SYNCED, null))
            }
        }

    /** حسم إعدادات المستخدم من السحابة؛ أخطاء القراءة تُصنَّف قابلة للإعادة عبر safeApiCall، والمنطقية برمزها. */
    private suspend fun resolveSettings(profileId: String): AppResult<ResolvedUserSettings> =
        when (val r = ps.mgtik.hotspot.core.result.safeApiCall { settingsReader.read(profileId) }) {
            is AppResult.Success -> when (val o = r.data) {
                is ps.mgtik.hotspot.data.cloud.source.ProfileSettingsReader.Result.Ok -> AppResult.Success(o.settings)
                is ps.mgtik.hotspot.data.cloud.source.ProfileSettingsReader.Result.Invalid -> AppResult.Error(ApiError(o.code, o.detail))
            }
            is AppResult.Error -> r
            is AppResult.Loading -> AppResult.Error(ApiError.unknownError("Unexpected loading state"))
        }

    /**
     * يقارن الباقة على الراوتر بالمحسوم (سرعة/جلسات). تعذّر القراءة لا يمنع (الراوتر غير متاح يُعالَج بحالة PENDING
     * عند الإنشاء)، أما اختلاف مقروء فيُرفض صراحةً حتى لا يُنشأ حساب يخالف إعدادات باقته.
     */
    private suspend fun verifyRouterProfile(profileName: String, settings: ResolvedUserSettings): AppResult.Error? {
        val config = routerConfigOrNull() ?: return null
        val actual = (userMan.getProfileSettings(config, profileName) as? AppResult.Success)?.data ?: return null
        // نفس فحص التوليد الجماعي حرفياً (سرعة/جلسات/حدود/صلاحية/سياسة بداية): منطق واحد للمسارين
        val diff = OperationalSettingsResolver.mismatches(settings, actual).map { it.name } +
            OperationalSettingsResolver.validityMismatches(settings, actual)
        return if (diff.isEmpty()) null
        else AppResult.Error(ApiError(OperationalSettingsResolver.ERR_ROUTER_PROFILE_OUT_OF_SYNC, "Router profile '$profileName' differs from the package settings: $diff"))
    }

    override suspend fun ensureUsernameAvailable(username: String, operationKey: String): AppResult<Unit> {
        val own = ((cloudDataSource.lookupRecord(operationKey) as? AppResult.Success)?.data as? UserRecordLookup.Found)?.record
        if (own != null && own.routerUsername == username) return AppResult.Success(Unit)
        return usernameConflict(username) ?: AppResult.Success(Unit)
    }

    /** اسم الدخول محجوز؟ أرشيف محلي، أو مُدار/اشتراك سحابياً، أو موجود على الراوتر. تعذّر التحقق السحابي يمنع الإنشاء؛ تعذّر الراوتر لا يمنعه (يُحسم عند الإنشاء). */
    private suspend fun usernameConflict(username: String): AppResult.Error? {
        val taken = AppResult.Error(ApiError(SingleUserRules.ERR_USERNAME_TAKEN, "$username is already in use"))
        if (userArchiveDao.usernameExists(username)) return taken
        when (val r = cloudDataSource.isUsernameReserved(username)) {
            is AppResult.Success -> if (r.data) return taken
            is AppResult.Error -> return r
            is AppResult.Loading -> Unit
        }
        when (val sub = subscriptionRepository.findActiveSubscriptionByUsername(username)) {
            is AppResult.Success -> if (sub.data != null) return taken
            is AppResult.Error -> return sub
            is AppResult.Loading -> Unit
        }
        val config = routerConfigOrNull() ?: return null
        // User Manager وPPP وHotspot معاً: الحساب المحلي يُفحص قبل RADIUS فيحجب الاسم نفسه في User Manager
        val onRouter = routerAccounts.sourcesOf(config, username)
        return if (onRouter is AppResult.Success && onRouter.data.isNotEmpty()) taken else null
    }

    /**
     * ينشئ الحساب على الراوتر في User Manager (الاسم وكلمة السر والتعليق والباقة) ويتحقق بقراءة ثانية، ثم يسجّل النتيجة في السجل.
     * AlreadyExists على سجل جديد = اسم يخص حساباً مجهولاً على الراوتر ⇒ تراجع عن السجل (لا يتيم) وخطأ اسم محجوز؛
     * على إعادة محاولة = نجاح سابق ضاع إقراره ⇒ SYNCED دون إنشاء ثانٍ.
     */
    private suspend fun executeCreateOnRouter(record: LocalUserRecord, draft: NewNormalUser, settings: ResolvedUserSettings, isNew: Boolean): AppResult<CreatedUser> {
        suspend fun finish(status: UserSyncStatus, error: String?): AppResult<CreatedUser> {
            // فشل كتابة النتيجة سحابياً يُبقي السجل PENDING؛ إعادة المحاولة تلتقط الحساب الموجود وتعلّمه SYNCED
            val marked = cloudDataSource.markCreateResult(record.recordUuid, status, error)
            val effective = if (marked is AppResult.Error) UserSyncStatus.PENDING else status
            return AppResult.Success(CreatedUser(record.recordUuid, effective, error ?: (marked as? AppResult.Error)?.error?.message))
        }
        val config = routerConfigOrNull() ?: return finish(UserSyncStatus.PENDING, "NO_ROUTER_CONFIG: router is not configured")
        // التعليق لا يُرسَل إلا إذا أدخله المختص؛ لا وسم دفعة ضمني
        val comment = draft.comment.trim()
        when (val outcome = userMan.createUserClassified(config, draft.username, draft.password, comment, draft.routerProfileName.ifBlank { null }, disabled = false)) {
            is CreateOutcome.Created -> Unit
            is CreateOutcome.AlreadyExists -> if (isNew) {
                cloudDataSource.deleteLocalUserRecord(record.recordUuid)
                return AppResult.Error(ApiError(SingleUserRules.ERR_USERNAME_TAKEN, "${draft.username} already exists on the router"))
            }
            is CreateOutcome.Rejected -> return finish(UserSyncStatus.FAILED, "${ApiError.CODE_ROUTER_REJECTED}: ${outcome.message}")
            is CreateOutcome.Transient -> return finish(UserSyncStatus.PENDING, "${outcome.error.code}: ${outcome.error.message}")
            is CreateOutcome.Fatal -> return finish(UserSyncStatus.FAILED, "${outcome.error.code}: ${outcome.error.message}")
        }
        // تحقق بقراءة ثانية: لا نُعلن SYNCED قبل أن نرى الحساب على الراوتر وقيوده كما حُسمت
        return when (val e = userMan.getUserSnapshot(config, draft.username)) {
            is AppResult.Success -> {
                val snap = e.data
                when {
                    snap == null -> finish(UserSyncStatus.PENDING, "ERR_USER_ROUTER_CREATE_UNVERIFIED: account not found after creation")
                    !OperationalSettingsResolver.limitsMatch(settings.limits, snap.limitUptimeSeconds, snap.limitTransferBytes) ->
                        finish(UserSyncStatus.PENDING, "${OperationalSettingsResolver.ERR_ROUTER_LIMITS_UNVERIFIED}: router limits differ from the package limits")
                    else -> finish(UserSyncStatus.SYNCED, null)
                }
            }
            is AppResult.Error -> finish(UserSyncStatus.PENDING, "${e.error.code}: ${e.error.message}")
            is AppResult.Loading -> finish(UserSyncStatus.PENDING, "Unexpected loading state")
        }
    }

    override suspend fun adoptNullUser(routerUsername: String, ownerId: String, idempotencyKey: String): AppResult<Unit> {
        auditRepo.logAction("ADOPT_USER", "Adopting router user $routerUsername to owner $ownerId", LogSeverity.INFO)
        guardNotSubscriptionUsername(routerUsername)?.let { return it }
        val record = LocalUserRecord(
            recordUuid = UUID.randomUUID().toString(),
            routerUsername = routerUsername,
            ownerId = ownerId,
            origin = UserOrigin.ADOPTED,
            status = UserRecordStatus.ACTIVE
        )
        val created = cloudDataSource.createLocalRecord(record)
        if (created is AppResult.Success) {
            // المستخدم لم يعد «غير معرّف»: يُغلق سجل اكتشافه سحابياً ومحلياً بدل انتظار المطابقة التالية
            cloudDataSource.resolveDiscovery("null", routerUsername)
            localCache.removeDiscovery(cloudDataSource.discoveryIdFor("null", routerUsername))
        }
        return created
    }

    // ---------------------------------------------------------------------------------------------------------
    // حذف من الراوتر / إعادة تصدير / مزامنة / مستخدمو Null
    // ---------------------------------------------------------------------------------------------------------

    override suspend fun getRouterUserSnapshot(username: String, force: Boolean): AppResult<RouterUserSnapshot?> {
        val config = routerConfigOrNull() ?: return AppResult.Error(ApiError.routerNotConfigured())
        return userMan.getUserSnapshotShared(config, username, force)
    }

    override suspend fun getRouterUserPassword(username: String): AppResult<String?> {
        val config = routerConfigOrNull() ?: return AppResult.Error(ApiError.routerNotConfigured())
        return userMan.getUserPassword(config, username)
    }

    override suspend fun getCachedRouterSnapshot(recordUuid: String): ps.mgtik.hotspot.domain.model.CachedRouterSnapshot? =
        try {
            localCache.getRouterSnapshot(recordUuid)?.let { (snap, at) -> ps.mgtik.hotspot.domain.model.CachedRouterSnapshot(snap, at) }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            null // كاش تعذّرت قراءته: كأنه غير موجود، ولا يعطّل الشاشة
        }

    override suspend fun saveRouterSnapshot(recordUuid: String, snapshot: RouterUserSnapshot?, readAtMs: Long) {
        try {
            if (snapshot == null) localCache.deleteRouterSnapshot(recordUuid)
            else localCache.saveRouterSnapshot(recordUuid, snapshot.copy(password = null), readAtMs)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            // فشل الكتابة المحلية لا يُسقط عرض قراءة ناجحة
        }
    }

    override suspend fun getUsageSnapshot(force: Boolean): AppResult<UserUsageSnapshot> {
        val config = routerConfigOrNull() ?: return AppResult.Error(ApiError.routerNotConfigured())
        return userMan.usageOverviewSnapshot(config, force).map { snap ->
            val overview = snap.data
            val nowMs = System.currentTimeMillis()
            val nowSec = nowMs / 1000
            // قراءة من الكاش: ساعة الراوتر المقروءة قديمة بمقدار عمر القراءة، فنضيفه كي لا تنزاح حدود «اليوم»
            val ageSec = ((nowMs - snap.readAtMillis) / 1000).coerceAtLeast(0L)
            val axis = ps.mgtik.hotspot.domain.usecase.RouterTimeAxis.of(overview.routerNowSeconds?.plus(ageSec), nowSec)
            UserUsageSnapshot(
                states = ps.mgtik.hotspot.data.userman.UmUserStatus.classify(overview),
                activeToday = ps.mgtik.hotspot.data.userman.UmUserStatus.activeTodayUsers(overview.sessions, axis, nowSec, java.time.ZoneId.systemDefault()),
                readAtMillis = snap.readAtMillis,
                liveNow = overview.sessions.filter { it.isLive }.mapTo(HashSet()) { it.username.trim().lowercase() }.apply { remove("") }
            )
        }
    }

    override suspend fun getStoredUserPassword(recordUuid: String): AppResult<String?> {
        val record = when (val r = foundRecord(recordUuid)) {
            is AppResult.Success -> r.data
            is AppResult.Error -> return r
            is AppResult.Loading -> return AppResult.Error(ApiError.unknownError("Unexpected loading state"))
        }
        if (record.origin != UserOrigin.GENERATED) return AppResult.Success(null)
        val lookup = if (!record.batchId.isNullOrBlank()) cloudDataSource.getVoucherSource(record.batchId, record.routerUsername)
            else cloudDataSource.getSingleUserSource(recordUuid)
        return when (lookup) {
            is AppResult.Success -> AppResult.Success(lookup.data?.password)
            is AppResult.Error -> lookup
            is AppResult.Loading -> AppResult.Error(ApiError.unknownError("Unexpected loading state"))
        }
    }

    override suspend fun getUserAdminDetails(recordUuid: String): AppResult<UserAdminDetails?> {
        val record = when (val r = foundRecord(recordUuid)) {
            is AppResult.Success -> r.data
            is AppResult.Error -> return r
            is AppResult.Loading -> return AppResult.Error(ApiError.unknownError("Unexpected loading state"))
        }
        if (record.origin != UserOrigin.GENERATED) return AppResult.Success(null)
        return when (val r = cloudDataSource.getUserAdminDetails(recordUuid, record.batchId)) {
            is AppResult.Success -> AppResult.Success(r.data)
            is AppResult.Error -> r
            is AppResult.Loading -> AppResult.Error(ApiError.unknownError("Unexpected loading state"))
        }
    }

    private fun routerConfigOrNull() = routerState.status.value.config.takeIf { it.host.isNotBlank() }

    /**
     * المشترك الشهري (SUBSCRIPTION) تُدار حالته وراوتره من دورة حياة الاشتراك فقط (إيقاف/استئناف/إلغاء/تجديد/انتهاء)،
     * فعمليات المستخدم العادي (تعطيل/أرشفة/تعديل/حذف/إعادة تصدير/مزامنة) تُرفض عليه كي لا تتعارض معها.
     * الكاش المحلي كافٍ: التصنيف ثابت منذ الإنشاء، والسجل غير الموجود لا يُرفض هنا (تتولاه الدوال نفسها).
     */
    private suspend fun subscriptionManagedError(recordUuid: String): AppResult.Error? =
        if (localCache.getUserByUuid(recordUuid)?.systemClass == SystemClass.SUBSCRIPTION)
            AppResult.Error(ApiError(SystemClassRules.ERR_USER_SUBSCRIPTION_MANAGED, "Subscriber is managed by its subscription"))
        else null

    private suspend fun foundRecord(recordUuid: String): AppResult<LocalUserRecord> =
        when (val r = operationPorts.lookup(recordUuid)) {
            is AppResult.Success -> (r.data as? UserRecordLookup.Found)?.record?.let { rec ->
                // فحص النوع على السجل السحابي الحاكم (يغطي حالة غياب السجل من الكاش المحلي)
                SystemClassRules.normalOpsError(rec)?.let { code ->
                    AppResult.Error(ApiError(code, "Subscriber is managed by its subscription"))
                } ?: AppResult.Success(rec)
            } ?: AppResult.Error(ApiError("USER_NOT_FOUND", "User record not found"))
            is AppResult.Error -> r
            is AppResult.Loading -> AppResult.Error(ApiError.unknownError("Unexpected loading state"))
        }

    /** طابور أمر على سجل: أمر مماثل معلّق ⇒ هو نفسه (لا تكرار)، وأمر مختلف معلّق ⇒ خطأ. */
    private suspend fun queueUserCommand(type: OfflineCommandType, kind: UserPendingKind, recordUuid: String, key: String, payload: String = recordUuid): AppResult<UserOperationOutcome> {
        livePendingKindFor(recordUuid)?.let { existing ->
            return if (existing == kind) AppResult.Success(UserOperationOutcome.QUEUED)
            else AppResult.Error(ApiError(UserEditRules.ERR_OPERATION_PENDING, "Another operation is pending for this user"))
        }
        queueCommand(type, payload, key)
        return AppResult.Success(UserOperationOutcome.QUEUED)
    }

    override suspend fun deleteUserFromRouter(recordUuid: String, idempotencyKey: String, skipQueue: Boolean): AppResult<UserOperationOutcome> {
        return when (val result = deleteUsersFromRouter(listOf(recordUuid))) {
            is AppResult.Success -> {
                val item = result.data.items.firstOrNull()
                when (item?.status) {
                    LocalUmDeleteStatus.DELETED, LocalUmDeleteStatus.ALREADY_ABSENT ->
                        AppResult.Success(UserOperationOutcome.COMPLETED)
                    LocalUmDeleteStatus.SKIPPED_SUBSCRIPTION ->
                        AppResult.Error(ApiError(SystemClassRules.ERR_USER_SUBSCRIPTION_MANAGED, item.detail ?: "Subscription account is protected"))
                    LocalUmDeleteStatus.SKIPPED_PENDING ->
                        AppResult.Error(ApiError(UserEditRules.ERR_OPERATION_PENDING, item.detail ?: "Another operation is pending"))
                    else -> AppResult.Error(ApiError("ERR_UM_DELETE", item?.detail ?: "User Manager account was not deleted", retryable = item?.status == LocalUmDeleteStatus.UNVERIFIED))
                }
            }
            is AppResult.Error -> result
            is AppResult.Loading -> AppResult.Error(ApiError.unknownError("Unexpected loading state"))
        }
    }

    override suspend fun deleteUsersFromRouter(
        recordUuids: List<String>,
        shouldCancel: suspend () -> Boolean,
        onBatch: suspend (done: Int, total: Int) -> Unit
    ): AppResult<LocalUmDeleteResult> = localUmMutationMutex.withLock {
        val requested = recordUuids.distinct()
        if (requested.isEmpty()) return@withLock AppResult.Success(LocalUmDeleteResult(emptyList()))
        val records = try {
            localCache.getManagedUsersFlow().first().associateBy { it.recordUuid }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) { return@withLock AppResult.Error(ApiError.mapThrowable(e)) }
        val pending = try {
            offlineRepo.getPendingCommands().first()
                .filterNot { it.isDead }
                .mapNotNull { targetOf(it) }
                .groupBy({ it.second }, { it.first })
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) { return@withLock AppResult.Error(ApiError.mapThrowable(e)) }

        val output = LinkedHashMap<String, LocalUmDeleteItemResult>()
        val eligible = ArrayList<LocalUserRecord>()
        for (uuid in requested) {
            val record = records[uuid]
            when {
                record == null -> output[uuid] = LocalUmDeleteItemResult(uuid, uuid, LocalUmDeleteStatus.FAILED, "Local Room record not found")
                record.systemClass == SystemClass.SUBSCRIPTION ->
                    output[uuid] = LocalUmDeleteItemResult(uuid, record.routerUsername, LocalUmDeleteStatus.SKIPPED_SUBSCRIPTION, "Monthly subscription account is protected")
                pending[uuid].orEmpty().any { it != UserPendingKind.DELETE_FROM_ROUTER } ->
                    output[uuid] = LocalUmDeleteItemResult(uuid, record.routerUsername, LocalUmDeleteStatus.SKIPPED_PENDING, "Another operation is pending for this account")
                else -> eligible += record
            }
        }
        if (eligible.isEmpty()) {
            return@withLock AppResult.Success(
                LocalUmDeleteResult(requested.map { id ->
                    output[id] ?: LocalUmDeleteItemResult(id, records[id]?.routerUsername ?: id, LocalUmDeleteStatus.NOT_ATTEMPTED)
                })
            )
        }
        val config = routerConfigOrNull() ?: return@withLock AppResult.Error(ApiError.routerNotConfigured())
        var batches = 0
        var cancelled = false

        val routerResult = userMan.withLocalDialect(config, RouterOpKind.BULK) { api, dialect ->
            // قراءة واحدة للمستخدمين وروابط البروفايل والجلسات قبل تحديد المستهدفين.
            val inventory = dialect.readInventory(api)
            val assignments = inventory.assignments
            val liveUsers = dialect.liveSessions(api).asSequence()
                .filter { it.isLive }.map { it.username.lowercase() }.toHashSet()
            val routerUsers = inventory.users.associateBy { it.name.lowercase() }

            val absent = eligible.filter { it.routerUsername.lowercase() !in routerUsers }
            if (absent.isNotEmpty()) {
                val now = System.currentTimeMillis()
                val snapshots = absent.map { record ->
                    val cached = localCache.getRouterSnapshot(record.recordUuid)
                    val usage = cached?.let {
                        ArchiveUsage(it.first.copy(password = null), it.second, ArchiveUsageSource.CACHED)
                    } ?: ArchiveUsage.UNAVAILABLE
                    UserArchiveSnapshotEntity.create(
                        record = record, ownerName = null, reason = "deleted_from_user_manager",
                        archivedBy = null, archivedAt = now, routerState = RouterDisableState.ABSENT,
                        routerHost = config.host, usage = usage, finalized = true
                    )
                }
                userArchiveDao.upsertAll(snapshots)
                localCache.removeManagedUsers(absent.map { it.recordUuid })
                absent.forEach { output[it.recordUuid] = LocalUmDeleteItemResult(it.recordUuid, it.routerUsername, LocalUmDeleteStatus.ALREADY_ABSENT) }
            }

            val candidates = eligible.mapNotNull { record ->
                val user = routerUsers[record.routerUsername.lowercase()] ?: return@mapNotNull null
                when {
                    user.name.lowercase() in liveUsers -> {
                        output[record.recordUuid] = LocalUmDeleteItemResult(record.recordUuid, record.routerUsername, LocalUmDeleteStatus.SKIPPED_LIVE, "Active User Manager session")
                        null
                    }
                    assignments == null || !assignments.complete -> {
                        output[record.recordUuid] = LocalUmDeleteItemResult(record.recordUuid, record.routerUsername, LocalUmDeleteStatus.FAILED, "Profile-assignment inventory unavailable or incomplete; deletion blocked")
                        null
                    }
                    else -> {
                        val assignmentRows = assignments.byUser[user.name.lowercase()].orEmpty()
                        val states = ps.mgtik.hotspot.domain.umengine.AssignmentFactory
                            .build(user.name, assignmentRows, System.currentTimeMillis()).map { it.state }
                        val subscriptionEvidence = if (assignmentRows.isEmpty() && !user.packageName.isNullOrBlank()) {
                            ps.mgtik.hotspot.domain.cleanup.SubscriptionEvidence.RUNNING
                        } else {
                            ps.mgtik.hotspot.domain.cleanup.SubscriptionEvidence.of(states, assignments.complete)
                        }
                        when (subscriptionEvidence) {
                            ps.mgtik.hotspot.domain.cleanup.SubscriptionEvidence.RUNNING,
                            ps.mgtik.hotspot.domain.cleanup.SubscriptionEvidence.WAITING -> {
                                output[record.recordUuid] = LocalUmDeleteItemResult(
                                    record.recordUuid, record.routerUsername, LocalUmDeleteStatus.SKIPPED_SUBSCRIPTION,
                                    "User has an active or waiting User Manager profile assignment"
                                )
                                null
                            }
                            ps.mgtik.hotspot.domain.cleanup.SubscriptionEvidence.UNKNOWN -> {
                                output[record.recordUuid] = LocalUmDeleteItemResult(
                                    record.recordUuid, record.routerUsername, LocalUmDeleteStatus.FAILED,
                                    "Profile-assignment state is incomplete; deletion blocked"
                                )
                                null
                            }
                            else -> record to user
                        }
                    }
                }
            }

            var cursor = 0
            var adaptiveSize = 25
            while (cursor < candidates.size) {
                if (shouldCancel()) {
                    cancelled = true
                    candidates.drop(cursor).forEach { (record, _) ->
                        output[record.recordUuid] = LocalUmDeleteItemResult(record.recordUuid, record.routerUsername, LocalUmDeleteStatus.NOT_ATTEMPTED, "Cancelled before the next batch")
                    }
                    break
                }
                val batch = candidates.subList(cursor, minOf(cursor + adaptiveSize, candidates.size)).toList()
                val now = System.currentTimeMillis()
                val archiveRows = batch.map { (record, user) ->
                    val raw = assignments?.byUser?.get(user.name.lowercase()).orEmpty()
                    val profileRows = raw.mapNotNull { row ->
                        val profileName = row.profile?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                        val state = when (ps.mgtik.hotspot.domain.umengine.ProfileStateMapping.DEFAULT.resolve(row.rawState)) {
                            ps.mgtik.hotspot.domain.umengine.ProfileState.ACTIVE,
                            ps.mgtik.hotspot.domain.umengine.ProfileState.RUNNING -> UserProfileState.ACTIVE
                            ps.mgtik.hotspot.domain.umengine.ProfileState.WAITING -> UserProfileState.WAITING
                            ps.mgtik.hotspot.domain.umengine.ProfileState.USED -> UserProfileState.USED
                            else -> UserProfileState.UNKNOWN
                        }
                        UserProfileAssignment(profileName, state, row.endTimeEpochSeconds)
                    }
                    val snapshot = RouterUserSnapshot(
                        password = null, profile = user.packageName, comment = user.comment, disabled = user.disabled,
                        packageResolved = !user.packageName.isNullOrBlank(),
                        profileAssignments = profileRows, assignmentsRead = assignments?.complete == true,
                        profilesCurrentOnly = dialect.generation == UmGeneration.V6
                    )
                    UserArchiveSnapshotEntity.create(
                        record = record, ownerName = null, reason = "deleted_from_user_manager",
                        archivedBy = null, archivedAt = now, routerState = RouterDisableState.ABSENT,
                        routerHost = config.host, usage = ArchiveUsage(snapshot, now, ArchiveUsageSource.LIVE),
                        finalized = false
                    )
                }
                // الأرشيف المحلي يُكتب قبل إرسال أوامر الحذف، ولا يحمل كلمة المرور.
                userArchiveDao.upsertAll(archiveRows)
                val started = System.currentTimeMillis()
                var commandError: String? = null
                var verificationLost = false
                var confirmed = emptyList<Pair<LocalUserRecord, UmUser>>()
                // بعد بدء أوامر الحذف لا نسمح لإلغاء الشاشة بتجاوز التحقق أو تحديث Room.
                // الإلغاء يُفحص عند بداية الدفعة التالية فقط.
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                    try {
                        dialect.deleteUsersBulk(api, batch.map { it.second }, assignments)
                    } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                    catch (e: Exception) { commandError = e.message ?: e.javaClass.simpleName }

                    // تحقق واحد بعد الدفعة بدلاً من قراءة بعد كل مستخدم.
                    val remaining = try {
                        dialect.listUserNames(api).mapTo(HashSet()) { it.first.lowercase() }
                    } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                    catch (e: Exception) {
                        batch.forEach { (record, _) ->
                            output[record.recordUuid] = LocalUmDeleteItemResult(record.recordUuid, record.routerUsername, LocalUmDeleteStatus.UNVERIFIED, "RouterOS reply was lost; recheck before retry")
                        }
                        verificationLost = true
                        emptySet<String>()
                    }
                    if (!verificationLost) {
                        confirmed = batch.filter { it.second.name.lowercase() !in remaining }
                        if (confirmed.isNotEmpty()) {
                            userArchiveDao.markFinalizedAll(confirmed.map { it.first.recordUuid })
                            localCache.removeManagedUsers(confirmed.map { it.first.recordUuid })
                            confirmed.forEach { (record, _) ->
                                output[record.recordUuid] = LocalUmDeleteItemResult(record.recordUuid, record.routerUsername, LocalUmDeleteStatus.DELETED)
                            }
                        }
                        batch.filter { it.second.name.lowercase() in remaining }.forEach { (record, _) ->
                            output[record.recordUuid] = LocalUmDeleteItemResult(
                                record.recordUuid, record.routerUsername,
                                if (commandError == null) LocalUmDeleteStatus.FAILED else LocalUmDeleteStatus.UNVERIFIED,
                                commandError ?: "RouterOS still reports this account"
                            )
                        }
                    }
                }
                if (verificationLost) {
                    candidates.drop(cursor + batch.size).forEach { (record, _) ->
                        output[record.recordUuid] = LocalUmDeleteItemResult(record.recordUuid, record.routerUsername, LocalUmDeleteStatus.NOT_ATTEMPTED, "Stopped after connection interruption")
                    }
                    break
                }
                batches++
                cursor += batch.size
                val elapsed = System.currentTimeMillis() - started
                adaptiveSize = when {
                    commandError != null -> (adaptiveSize / 2).coerceAtLeast(5)
                    elapsed < 1500L -> (adaptiveSize + 5).coerceAtMost(50)
                    elapsed > 8000L -> (adaptiveSize / 2).coerceAtLeast(5)
                    else -> adaptiveSize
                }
                val completed = output.values.count { it.status != LocalUmDeleteStatus.NOT_ATTEMPTED }
                onBatch(completed, requested.size)
                auditRepo.logAction(
                    "UM_BULK_DELETE_BATCH",
                    "Batch $batches: confirmed=${confirmed.size}, remaining=${batch.size - confirmed.size}, elapsedMs=$elapsed",
                    if (commandError == null) LogSeverity.INFO else LogSeverity.ERROR
                )
                if (commandError != null) {
                    candidates.drop(cursor).forEach { (record, _) ->
                        output.putIfAbsent(record.recordUuid, LocalUmDeleteItemResult(record.recordUuid, record.routerUsername, LocalUmDeleteStatus.NOT_ATTEMPTED, "Stopped after a partially failed batch"))
                    }
                    break
                }
            }
            LocalUmDeleteResult(
                requested.map { id -> output[id] ?: LocalUmDeleteItemResult(id, records[id]?.routerUsername ?: id, LocalUmDeleteStatus.NOT_ATTEMPTED) },
                cancelled, batches
            )
        }

        when (routerResult) {
            is AppResult.Success -> {
                val uncertain = routerResult.data.items.filter { it.status == LocalUmDeleteStatus.UNVERIFIED }
                val finalResult = if (uncertain.isEmpty()) routerResult
                else {
                    // انقطع رد الراوتر: إعادة اتصال وقراءة الأسماء قبل إعلان الحذف أو إعادة إرسال الأمر.
                    val recheck = userMan.withLocalDialect(config, RouterOpKind.BULK) { api, dialect ->
                        dialect.listUserNames(api).mapTo(HashSet()) { it.first.lowercase() }
                    }
                    if (recheck !is AppResult.Success) routerResult
                    else {
                        val confirmed = uncertain.filter { it.username.lowercase() !in recheck.data }
                        if (confirmed.isNotEmpty()) {
                            userArchiveDao.markFinalizedAll(confirmed.map { it.recordUuid })
                            localCache.removeManagedUsers(confirmed.map { it.recordUuid })
                        }
                        AppResult.Success(routerResult.data.copy(items = routerResult.data.items.map { item ->
                            if (item.status != LocalUmDeleteStatus.UNVERIFIED) item
                            else if (item.username.lowercase() !in recheck.data)
                                item.copy(status = LocalUmDeleteStatus.DELETED, detail = "Confirmed absent after reconnect")
                            else item.copy(detail = "Still present on RouterOS; safe to retry after review")
                        }))
                    }
                }
                val confirmedCount = (finalResult as? AppResult.Success)?.data?.items?.count {
                    it.status == LocalUmDeleteStatus.DELETED || it.status == LocalUmDeleteStatus.ALREADY_ABSENT
                } ?: 0
                auditRepo.logAction("UM_BULK_DELETE_RESULT", "Confirmed $confirmedCount of ${requested.size} selected accounts", LogSeverity.INFO)
                finalResult
            }
            is AppResult.Error -> {
                auditRepo.logAction("UM_BULK_DELETE_FAILED", routerResult.error.message, LogSeverity.ERROR)
                routerResult
            }
            is AppResult.Loading -> AppResult.Error(ApiError.unknownError("Unexpected loading state"))
        }
    }

    override suspend fun reExportUserToRouter(recordUuid: String, idempotencyKey: String, skipQueue: Boolean): AppResult<UserOperationOutcome> {
        auditRepo.logAction("RE_EXPORT_USER", "Re-exporting user to router: $recordUuid", LogSeverity.INFO)
        subscriptionManagedError(recordUuid)?.let { return it }
        if (localCache.getUserByUuid(recordUuid)?.ownerId == "router-local") {
            return AppResult.Error(ApiError("ERR_UM_LOCAL_REEXPORT", "Router-local User Manager accounts do not use cloud re-export. Recreate or repair them through the local User Manager workflow."))
        }
        if (!skipQueue) return queueUserCommand(OfflineCommandType.RE_EXPORT_USER, UserPendingKind.REEXPORT, recordUuid, idempotencyKey)

        val record = when (val r = foundRecord(recordUuid)) {
            is AppResult.Success -> r.data
            is AppResult.Error -> return r
            is AppResult.Loading -> return AppResult.Error(ApiError.unknownError("Unexpected loading state"))
        }
        val config = routerConfigOrNull() ?: return AppResult.Error(ApiError.routerNotConfigured())
        val wantDisabled = record.status == UserRecordStatus.DISABLED

        val present = when (val e = userMan.exists(config, record.routerUsername)) {
            is AppResult.Success -> e.data
            is AppResult.Error -> return e
            is AppResult.Loading -> return AppResult.Error(ApiError.unknownError("Unexpected loading state"))
        }
        if (present) {
            // موجود أصلاً (إعادة تنفيذ بعد نجاح ضاع إقراره): لا إنشاء مكرر، نكتفي بفرض الحالة
            val enforced = userMan.enforceDisabledState(config, record.routerUsername, wantDisabled)
            if (enforced is AppResult.Error) return enforced
        } else {
            val batchId = record.batchId
            // مولَّد بدفعة ⇒ المصدر كرت الدفعة؛ مولَّد بلا دفعة (إنشاء فردي من S16) ⇒ مصدر الإنشاء المحفوظ في سجله؛ متبنّى ⇒ لا مصدر
            val source = if (record.origin == UserOrigin.GENERATED) {
                val lookup = if (!batchId.isNullOrBlank()) cloudDataSource.getVoucherSource(batchId, record.routerUsername)
                    else cloudDataSource.getSingleUserSource(recordUuid)
                when (lookup) {
                    is AppResult.Success -> lookup.data
                    is AppResult.Error -> return lookup
                    is AppResult.Loading -> return AppResult.Error(ApiError.unknownError("Unexpected loading state"))
                }
            } else null
            if (source == null) {
                return AppResult.Error(ApiError(UserEditRules.ERR_REEXPORT_SOURCE_MISSING, "No stored password/profile for ${record.routerUsername}"))
            }
            val comment = source.userComment.trim()
            when (val outcome = userMan.createUserClassified(config, source.username, source.password, comment, source.profileName.ifBlank { null }, disabled = wantDisabled)) {
                is CreateOutcome.Created, is CreateOutcome.AlreadyExists -> Unit
                is CreateOutcome.Rejected -> return AppResult.Error(ApiError(ApiError.CODE_ROUTER_REJECTED, outcome.message))
                is CreateOutcome.Transient -> return AppResult.Error(ApiError(outcome.error.code, outcome.error.message, retryable = true))
                is CreateOutcome.Fatal -> return AppResult.Error(ApiError(outcome.error.code, outcome.error.message, retryable = false))
            }
        }
        val resolved = cloudDataSource.resolveDiscovery("missing", recordUuid)
        if (resolved is AppResult.Error) return resolved
        val touched = cloudDataSource.updateUserStatus(recordUuid, record.status, UserSyncStatus.SYNCED, "RE_EXPORT_USER")
        if (touched is AppResult.Error) return touched
        localCache.removeDiscovery(cloudDataSource.discoveryIdFor("missing", recordUuid))
        localCache.saveManagedUsers(listOf(record.copy(syncStatus = UserSyncStatus.SYNCED, lastAction = "RE_EXPORT_USER")))
        auditRepo.logAction("RE_EXPORT_USER_DONE", "User re-exported to router: $recordUuid", LogSeverity.INFO)
        return AppResult.Success(UserOperationOutcome.COMPLETED)
    }
    /**
     * تجديد مستخدم NORMAL = إضافة إسناد جديد للباقة (الحالية أو المختارة) فوق إسنادات User Manager السابقة؛ لا حذف لشيء ولا مستخدم جديد.
     * يختلف عن تجديد المشترك الشهري عمداً: ذاك يملكه SubscriptionEngine (فترة + فاتورة اشتراك) ويُرفض هنا ([subscriptionManagedError]).
     * skipQueue=false ⇒ الطابور، والأمر المماثل المعلّق هو نفسه (الضغط المتكرر لا يُنتج أمراً ثانياً).
     * التنفيذ المباشر: الحساب موجود على الراوتر ← حسم الباقة ← إسناد صريح (renew) ← تسجيل النتيجة. ما بعد نجاح الراوتر لا يُعاد
     * بخطأ قابل للإعادة (إعادة الإسناد على v6 قد تُكرّره): فشل تسجيل السحابة يُسجَّل في السجل فقط والراوتر هو المرجع.
     */
    private suspend fun writeRenewalAudit(action: String, detail: String, severity: LogSeverity): Boolean =
        try {
            when (auditRepo.logAction(action, detail, severity)) {
                is AppResult.Success -> true
                is AppResult.Error, is AppResult.Loading -> false
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }

    override suspend fun renewUserPackage(recordUuid: String, idempotencyKey: String, skipQueue: Boolean, target: RenewTarget?): AppResult<UserOperationOutcome> {
        subscriptionManagedError(recordUuid)?.let { return it }
        if (target != null && (target.profileId.isBlank() || target.routerProfileName.isBlank())) {
            return AppResult.Error(ApiError(SingleUserRules.ERR_PROFILE_REQUIRED, "Renewal package is required"))
        }
        val localRecord = localCache.getUserByUuid(recordUuid)
        if (localRecord != null && localRecord.ownerId == "router-local") {
            val config = routerConfigOrNull() ?: return AppResult.Error(ApiError.routerNotConfigured())
            val current = when (val found = userMan.findUser(config, localRecord.routerUsername)) {
                is AppResult.Success -> found.data ?: return AppResult.Error(ApiError(UserEditRules.ERR_MISSING_ON_ROUTER, "User is not present on RouterOS"))
                is AppResult.Error -> return found
                is AppResult.Loading -> return AppResult.Error(ApiError.unknownError("Unexpected loading state"))
            }
            val profileName = target?.routerProfileName ?: current.packageName?.takeIf { it.isNotBlank() }
                ?: return AppResult.Error(ApiError(SingleUserRules.ERR_PROFILE_REQUIRED, "No User Manager profile is assigned"))
            when (val activated = userMan.activatePackage(config, localRecord.routerUsername, profileName, renew = true)) {
                is AppResult.Error -> return activated
                is AppResult.Loading -> return AppResult.Error(ApiError.unknownError("Unexpected loading state"))
                is AppResult.Success -> Unit
            }
            val now = java.util.Date(System.currentTimeMillis()).toSortableIso()
            val auditOk = writeRenewalAudit(
                "RENEW_USER_PACKAGE_LOCAL",
                "Renewed User Manager profile $profileName for ${localRecord.routerUsername} on RouterOS only",
                LogSeverity.INFO
            )
            localCache.saveManagedUsers(listOf(localRecord.copy(
                lastAction = "RENEW_USER_PACKAGE_LOCAL",
                lastActionResult = if (auditOk) "SUCCESS" else "SUCCESS_AUDIT_FAILED",
                lastActionAt = now,
                updatedAt = now
            )))
            return AppResult.Success(UserOperationOutcome.COMPLETED)
        }
        if (target != null && (target.profileId.isBlank() || target.routerProfileName.isBlank())) {
            return AppResult.Error(ApiError(SingleUserRules.ERR_PROFILE_REQUIRED, "Renewal package is required"))
        }
        if (!skipQueue) {
            if (localCache.getUserByUuid(recordUuid) == null) return AppResult.Error(ApiError("USER_NOT_FOUND", "User record not found in local cache"))
            return queueUserCommand(
                OfflineCommandType.RENEW_USER_PACKAGE, UserPendingKind.RENEW, recordUuid, idempotencyKey,
                payload = CommandCodec.encode(UserRenewPayload(recordUuid, target))
            )
        }

        val record = when (val r = foundRecord(recordUuid)) {
            is AppResult.Success -> r.data
            is AppResult.Error -> return r
            is AppResult.Loading -> return AppResult.Error(ApiError.unknownError("Unexpected loading state"))
        }
        val config = routerConfigOrNull() ?: return AppResult.Error(ApiError.routerNotConfigured())
        val onRouter = when (val f = userMan.findUser(config, record.routerUsername)) {
            is AppResult.Success -> f.data ?: return AppResult.Error(ApiError(UserEditRules.ERR_MISSING_ON_ROUTER, "User ${record.routerUsername} is not on the router"))
            is AppResult.Error -> return f
            is AppResult.Loading -> return AppResult.Error(ApiError.unknownError("Unexpected loading state"))
        }

        val routerProfile: String
        if (target != null) {
            // باقة أخرى: يُعاد التحقق من السحابة (NORMAL) ومن تطابقها مع الراوتر قبل أي كتابة، كما في إنشاء المستخدم الفردي
            when (val c = cloudDataSource.normalProfileError(target.profileId)) {
                is AppResult.Success -> c.data?.let { return AppResult.Error(ApiError(it, "Renewal package is not a NORMAL package")) }
                is AppResult.Error -> return c
                is AppResult.Loading -> return AppResult.Error(ApiError.unknownError("Unexpected loading state"))
            }
            val settings = when (val r = resolveSettings(target.profileId)) {
                is AppResult.Success -> r.data
                is AppResult.Error -> return r
                is AppResult.Loading -> return AppResult.Error(ApiError.unknownError("Unexpected loading state"))
            }
            verifyRouterProfile(target.routerProfileName, settings)?.let { return it }
            routerProfile = target.routerProfileName
        } else {
            routerProfile = when (val c = currentPackageFor(record, onRouter.packageName)) {
                is AppResult.Success -> c.data ?: return AppResult.Error(ApiError(UserRenewRules.ERR_NO_CURRENT_PACKAGE, "No current package is known for ${record.routerUsername}"))
                is AppResult.Error -> return c
                is AppResult.Loading -> return AppResult.Error(ApiError.unknownError("Unexpected loading state"))
            }
        }

        when (val a = userMan.activatePackage(config, record.routerUsername, routerProfile, renew = true)) {
            is AppResult.Error -> return a
            is AppResult.Loading -> return AppResult.Error(ApiError.unknownError("Unexpected loading state"))
            is AppResult.Success -> Unit
        }

        // الراوتر نجح: ما بعده تسجيل فقط ولا يُعاد به الإسناد
        val newStatus = UserRenewRules.statusAfterRenew(record.status)
        val marked = cloudDataSource.markRenewed(recordUuid, newStatus, routerProfile, target?.profileId, "RENEW_USER_PACKAGE")
        if (marked is AppResult.Error) {
            writeRenewalAudit("RENEW_USER_PACKAGE", "Renewed on router but the record update failed for $recordUuid: ${marked.error.code}", LogSeverity.ERROR)
        } else {
            localCache.saveManagedUsers(listOf(record.copy(status = newStatus, syncStatus = UserSyncStatus.SYNCED, lastAction = "RENEW_USER_PACKAGE")))
        }
        val auditOk = writeRenewalAudit(
            "RENEW_USER_PACKAGE_DONE",
            "Package $routerProfile assigned to ${record.routerUsername} (previous assignments kept)",
            LogSeverity.INFO
        )
        if (!auditOk && marked !is AppResult.Error) {
            val now = java.util.Date(System.currentTimeMillis()).toSortableIso()
            localCache.saveManagedUsers(listOf(record.copy(
                status = newStatus,
                syncStatus = UserSyncStatus.SYNCED,
                lastAction = "RENEW_USER_PACKAGE",
                lastActionResult = "SUCCESS_AUDIT_FAILED",
                lastActionAt = now,
                updatedAt = now
            )))
        }
        return AppResult.Success(UserOperationOutcome.COMPLETED)
    }

    /** الباقة الحالية للتجديد: الجارية على الراوتر ← آخر تجديد مسجَّل ← باقة الإنشاء (مولَّد فقط). null = غير معروفة. */
    private suspend fun currentPackageFor(record: LocalUserRecord, routerCurrent: String?): AppResult<String?> {
        if (!routerCurrent.isNullOrBlank()) return AppResult.Success(UserRenewRules.currentPackage(routerCurrent, null, null))
        val lastRenewed = when (val l = cloudDataSource.getLastRenewedProfile(record.recordUuid)) {
            is AppResult.Success -> l.data
            is AppResult.Error -> return l
            is AppResult.Loading -> return AppResult.Error(ApiError.unknownError("Unexpected loading state"))
        }
        if (!lastRenewed.isNullOrBlank() || record.origin != UserOrigin.GENERATED) {
            return AppResult.Success(UserRenewRules.currentPackage(null, lastRenewed, null))
        }
        val lookup = if (!record.batchId.isNullOrBlank()) cloudDataSource.getVoucherSource(record.batchId, record.routerUsername)
            else cloudDataSource.getSingleUserSource(record.recordUuid)
        return when (lookup) {
            is AppResult.Success -> AppResult.Success(UserRenewRules.currentPackage(null, null, lookup.data?.profileName))
            is AppResult.Error -> lookup
            is AppResult.Loading -> AppResult.Error(ApiError.unknownError("Unexpected loading state"))
        }
    }

    override suspend fun deleteLocalUserRecord(recordUuid: String, idempotencyKey: String): AppResult<Unit> {
        subscriptionManagedError(recordUuid)?.let { return it }
        val result = cloudDataSource.deleteLocalUserRecord(recordUuid)
        if (result is AppResult.Success) localCache.removeManagedUser(recordUuid)
        return result
    }

    /** غاب الحساب عن الراوتر ⇒ يُعاد إنشاؤه من كرته؛ موجود ⇒ تُعاد مزامنة حالته فقط. */
    override suspend fun retryCreationFailedUser(recordUuid: String, idempotencyKey: String): AppResult<Unit> {
        auditRepo.logAction("RETRY_USER_CREATION", "Retrying creation for user record: $recordUuid", LogSeverity.INFO)
        subscriptionManagedError(recordUuid)?.let { return it }
        val record = when (val r = foundRecord(recordUuid)) {
            is AppResult.Success -> r.data
            is AppResult.Error -> return r
            is AppResult.Loading -> return AppResult.Error(ApiError.unknownError("Unexpected loading state"))
        }
        val config = routerConfigOrNull() ?: return AppResult.Error(ApiError.routerNotConfigured())
        val present = when (val e = userMan.exists(config, record.routerUsername)) {
            is AppResult.Success -> e.data
            is AppResult.Error -> return e
            is AppResult.Loading -> return AppResult.Error(ApiError.unknownError("Unexpected loading state"))
        }
        return if (present) retryUserSync(recordUuid, idempotencyKey)
        else reExportUserToRouter(recordUuid, idempotencyKey, skipQueue = true).map { }
    }

    /**
     * يفرض حالة السجل على الراوتر (ACTIVE ⇒ disabled=no، DISABLED ⇒ disabled=yes) ويتحقق، ثم يعلّم السجل SYNCED.
     * EXPIRED لا يحدد تعطيلاً صريحاً فيُرفض. غياب الحساب عن الراوتر ⇒ يُفتح سجل MISSING ويُعاد خطأ (العلاج: إعادة التصدير).
     */
    override suspend fun retryUserSync(recordUuid: String, idempotencyKey: String): AppResult<Unit> {
        auditRepo.logAction("RETRY_USER_SYNC", "Retrying router sync for user record: $recordUuid", LogSeverity.INFO)
        subscriptionManagedError(recordUuid)?.let { return it }
        val record = when (val r = foundRecord(recordUuid)) {
            is AppResult.Success -> r.data
            is AppResult.Error -> return r
            is AppResult.Loading -> return AppResult.Error(ApiError.unknownError("Unexpected loading state"))
        }
        if (record.status == UserRecordStatus.EXPIRED) {
            return AppResult.Error(ApiError(UserEditRules.ERR_SYNC_NOT_APPLICABLE, "Expired users have no explicit router state to enforce"))
        }
        val config = routerConfigOrNull() ?: return AppResult.Error(ApiError.routerNotConfigured())
        val present = when (val e = userMan.enforceDisabledState(config, record.routerUsername, record.status == UserRecordStatus.DISABLED)) {
            is AppResult.Success -> e.data
            is AppResult.Error -> return e
            is AppResult.Loading -> return AppResult.Error(ApiError.unknownError("Unexpected loading state"))
        }
        if (!present) {
            cloudDataSource.openMissingDiscovery(recordUuid, record.routerUsername)
            return AppResult.Error(ApiError(UserEditRules.ERR_MISSING_ON_ROUTER, "User ${record.routerUsername} is not on the router"))
        }
        val touched = cloudDataSource.updateUserStatus(recordUuid, record.status, UserSyncStatus.SYNCED, "RETRY_USER_SYNC")
        if (touched is AppResult.Error) return touched
        localCache.saveManagedUsers(listOf(record.copy(syncStatus = UserSyncStatus.SYNCED, lastAction = "RETRY_USER_SYNC")))
        return AppResult.Success(Unit)
    }

    /** يمنع تنفيذ عملية «مجهول» على اسم صار مُداراً (تبنّاه جهاز آخر بين العرض والتنفيذ). */
    private suspend fun guardStillNull(routerUsername: String): AppResult<Unit>? =
        when (val m = cloudDataSource.isManagedUsername(routerUsername)) {
            is AppResult.Error -> m
            is AppResult.Success ->
                if (m.data) AppResult.Error(ApiError(UserEditRules.ERR_NULL_USER_NOW_MANAGED, "$routerUsername is now a managed user"))
                else guardNotSubscriptionUsername(routerUsername)
            is AppResult.Loading -> AppResult.Error(ApiError.unknownError("Unexpected loading state"))
        }

    /**
     * اشتراك قديم بلا سجل مستخدم يظهر على الراوتر كـ«غير معرّف»؛ لا يُتبنّى ولا يُعطَّل ولا يُحذف كمستخدم عادي.
     * تعذّر التحقق من الاشتراكات (شبكة) يمنع العملية بدل افتراض أنه غير مشترك.
     */
    private suspend fun guardNotSubscriptionUsername(routerUsername: String): AppResult<Unit>? {
        val subs = try {
            withTimeoutOrNull(QUEUE_PRECHECK_TIMEOUT_MS) { subscriptionRepository.getSubscriptions().first() }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        } ?: return AppResult.Error(ApiError(ApiError.CODE_TIMEOUT, "Cannot verify subscriptions for $routerUsername", retryable = true))
        return if (subs.any { it.customerUsername == routerUsername })
            AppResult.Error(ApiError(SystemClassRules.ERR_USER_SUBSCRIPTION_MANAGED, "$routerUsername belongs to a subscription"))
        else null
    }

    override suspend fun disableNullUser(routerUsername: String, idempotencyKey: String): AppResult<Unit> {
        auditRepo.logAction("DISABLE_NULL_USER", "Disabling unassigned router user: $routerUsername", LogSeverity.WARNING)
        val config = routerConfigOrNull() ?: return AppResult.Error(ApiError.routerNotConfigured())
        guardStillNull(routerUsername)?.let { return it }
        return when (val r = userMan.disableAndVerify(config, routerUsername)) {
            is AppResult.Error -> r
            is AppResult.Loading -> AppResult.Error(ApiError.unknownError("Unexpected loading state"))
            is AppResult.Success -> {
                // غاب عن الراوتر أصلاً ⇒ سجل «غير معرّف» قديم: يُغلق. معطَّل ⇒ يبقى مفتوحاً حتى يُتبنّى أو يُحذف.
                if (r.data == RouterDisableState.ABSENT) {
                    cloudDataSource.resolveDiscovery("null", routerUsername)
                    localCache.removeDiscovery(cloudDataSource.discoveryIdFor("null", routerUsername))
                }
                AppResult.Success(Unit)
            }
        }
    }

    override suspend fun deleteNullUser(routerUsername: String, idempotencyKey: String): AppResult<Unit> {
        auditRepo.logAction("DELETE_NULL_USER", "Deleting unassigned router user: $routerUsername", LogSeverity.WARNING)
        val config = routerConfigOrNull() ?: return AppResult.Error(ApiError.routerNotConfigured())
        guardStillNull(routerUsername)?.let { return it }
        when (val r = userMan.deleteAndVerify(config, routerUsername)) {
            is AppResult.Error -> return r
            else -> Unit
        }
        val resolved = cloudDataSource.resolveDiscovery("null", routerUsername)
        if (resolved is AppResult.Error) return resolved
        localCache.removeDiscovery(cloudDataSource.discoveryIdFor("null", routerUsername))
        return AppResult.Success(Unit)
    }

    /**
     * مطابقة حقيقية: أسماء المستخدمين على الراوتر مقابل السجلات السحابية، وتُسجَّل الفروق في discovery_records
     * (NULL يظهر في تبويب «غير المعرّفين» لتبنّيه). كان يعيد خطأ NOT_IMPLEMENTED فيبقى زر المزامنة في S16 دون وظيفة
     * ويبقى تبويب غير المعرّفين فارغاً دائماً لأن لا شيء في التطبيق يكتب سجلات الاكتشاف.
     */
    override suspend fun reconcileUserRegistry(): AppResult<Unit> {
        auditRepo.logAction("RECONCILE_USERS", "Reconciling user registry with router", LogSeverity.INFO)
        val config = routerState.status.value.config.takeIf { it.host.isNotBlank() }
            ?: return AppResult.Error(ApiError("NO_CONFIG", "Router connection is not configured"))
        val names = when (val r = userMan.getUsernamesWithComments(config)) {
            is AppResult.Success -> r.data.mapTo(HashSet()) { it.first }
            is AppResult.Error -> return r
            is AppResult.Loading -> return AppResult.Error(ApiError.unknownError("Unexpected loading state"))
        }
        val result = cloudDataSource.reconcileDiscovery(names)
        if (result is AppResult.Error) {
            auditRepo.logAction("RECONCILE_USERS_FAILED", "Reconcile failed: ${result.error.code}", LogSeverity.ERROR)
        }
        return result
    }
}
