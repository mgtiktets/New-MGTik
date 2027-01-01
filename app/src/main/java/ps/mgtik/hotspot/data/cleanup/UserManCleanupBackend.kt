package ps.mgtik.hotspot.data.cleanup

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import ps.mgtik.hotspot.core.network.RouterApi
import ps.mgtik.hotspot.core.network.RouterCommandRejected
import ps.mgtik.hotspot.core.network.RouterOpKind
import ps.mgtik.hotspot.core.result.ApiError
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.data.userman.UmGeneration
import ps.mgtik.hotspot.data.local.dao.GenerationDao
import ps.mgtik.hotspot.data.userman.UmUser
import ps.mgtik.hotspot.data.userman.UserManDialect
import ps.mgtik.hotspot.data.userman.UserManSource
import ps.mgtik.hotspot.domain.cleanup.BatchResult
import ps.mgtik.hotspot.domain.cleanup.CleanupBackend
import ps.mgtik.hotspot.domain.cleanup.CleanupField
import ps.mgtik.hotspot.domain.cleanup.CleanupItem
import ps.mgtik.hotspot.domain.cleanup.CleanupTarget
import ps.mgtik.hotspot.domain.cleanup.ItemOutcome
import ps.mgtik.hotspot.domain.cleanup.OutcomeKind
import ps.mgtik.hotspot.domain.cleanup.SubscriptionEvidence
import ps.mgtik.hotspot.domain.repository.IRouterStateManager
import javax.inject.Inject
import javax.inject.Singleton

/**
 * حذف User Manager عبر لهجتي RouterOS v6/v7 من خلال [UserManSource.withDialect] (لا اتصال بديل). كل عنصر يُعاد فحصه على الراوتر قبل حذفه
 * (ما زال موجوداً بالمعرّف نفسه وغير حيّ) ويُتحقق من غيابه بعد الحذف؛ لا نجاح بلا قراءة ثانية.
 * خطأ عنصر واحد لا يوقف الدفعة؛ انقطاع الاتصال يوسم العنصر الجاري UNVERIFIED والباقي NOT_ATTEMPTED ولا يُرمى الاستثناء
 * (حتى لا تضيع نتائج ما حُذف فعلاً قبل الانقطاع).
 */
@Singleton
class UserManCleanupBackend @Inject constructor(
    private val userMan: UserManSource,
    private val routerState: IRouterStateManager,
    private val records: CleanupRecords,
    private val generationDao: GenerationDao
) : CleanupBackend {

    override suspend fun deleteBatch(target: CleanupTarget, items: List<CleanupItem>): BatchResult {
        val out = LinkedHashMap<String, ItemOutcome>()
        val config = routerState.status.value.config.takeIf { it.host.isNotBlank() }
        if (config == null) {
            items.forEach { out[it.key] = ItemOutcome(OutcomeKind.NOT_ATTEMPTED, "router not configured") }
            return BatchResult(out, connectionLost = true)
        }
        if (target == CleanupTarget.LOGS) {
            items.forEach { out[it.key] = ItemOutcome(OutcomeKind.FAILED, "logs deletion is not supported") }
            return BatchResult(out)
        }
        val res = userMan.withDialect(config, RouterOpKind.STANDARD) { api, d ->
            // يُقرأ طابور التوليد داخل قفل جلسة الراوتر نفسه؛ لا يبدأ توليد متزامن بين فحص الأهلية والحذف.
            val pendingGenerationUsers = if (target == CleanupTarget.USERS) generationDao.pendingOperationUsernames().map { it.lowercase() }.toSet() else emptySet()
            when (target) {
                CleanupTarget.USERS -> UmCleanupOps.deleteUsers(api, d, items, out, pendingGenerationUsers) { records.archiveUmUser(it, config.host) }
                else -> UmCleanupOps.deleteSessions(api, d, items, out)
            }
        }
        val lost = when (res) {
            is AppResult.Success -> res.data
            is AppResult.Error -> {
                // فشل قبل أي أمر (اتصال/اكتشاف إصدار): لم يُرسَل شيء. وما سُجّل قبل الخطأ يبقى كما هو
                items.forEach { if (it.key !in out) out[it.key] = ItemOutcome(OutcomeKind.NOT_ATTEMPTED, res.error.message) }
                true
            }
            is AppResult.Loading -> true
        }
        return BatchResult(out, connectionLost = lost)
    }
}

/** عمليات الحذف الفعلية عبر عقد اللهجة (منفصلة عن الاتصال). كل دالة ترجع true عند انقطاع الاتصال أثناء الدفعة. */
internal object UmCleanupOps {
    /** يرجع true عند انقطاع الاتصال أثناء الدفعة. */
    suspend fun deleteUsers(
        api: RouterApi, d: UserManDialect, items: List<CleanupItem>, out: MutableMap<String, ItemOutcome>,
        pendingUsernames: Set<String> = emptySet(),
        archive: (UmUser) -> Unit = {}
    ): Boolean {
        val users = try { d.listUsers(api).associateBy { it.name.lowercase() } }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            items.forEach { out[it.key] = ItemOutcome(OutcomeKind.FAILED, "user inventory read failed: ${e.message.orEmpty().take(120)}") }
            return e !is RouterCommandRejected
        }
        val live = try { d.liveSessions(api).map { it.username.lowercase() }.toHashSet() }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            items.forEach { out[it.key] = ItemOutcome(OutcomeKind.FAILED, "live-session check failed: ${e.message.orEmpty().take(120)}") }
            return e !is RouterCommandRejected
        }
        val assignmentBulk = try { d.allAssignmentRows(api) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { null }

        val candidates = ArrayList<CleanupItem>()
        val now = System.currentTimeMillis()
        for (item in items) {
            val cur = users[item.key]
            when {
                cur == null -> out[item.key] = ItemOutcome(OutcomeKind.ALREADY_GONE)
                item.key in pendingUsernames -> out[item.key] = ItemOutcome(OutcomeKind.SKIPPED_PROTECTED, "pending generation operation")
                cur.id != item.rowId || cur.name.lowercase() != item.key -> out[item.key] = ItemOutcome(OutcomeKind.SKIPPED_CHANGED, "row changed")
                item.text(CleanupField.USER_PROFILE)?.lowercase() != cur.packageName?.lowercase() -> out[item.key] = ItemOutcome(OutcomeKind.SKIPPED_CHANGED, "profile changed")
                item.key in live -> out[item.key] = ItemOutcome(OutcomeKind.SKIPPED_LIVE)
                item.state(CleanupField.USER_STATE)?.let { (it == "DISABLED") != cur.disabled } == true ->
                    out[item.key] = ItemOutcome(OutcomeKind.SKIPPED_CHANGED, "disabled flag changed")
                item.text(CleanupField.USER_COMMENT).orEmpty() != cur.comment?.takeIf { it.isNotBlank() }.orEmpty() ->
                    out[item.key] = ItemOutcome(OutcomeKind.SKIPPED_CHANGED, "comment changed")
                assignmentBulk == null -> out[item.key] = ItemOutcome(OutcomeKind.SKIPPED_PROTECTED, "subscription evidence unavailable")
                else -> {
                    val rows = assignmentBulk.byUser[item.key].orEmpty()
                    val states = ps.mgtik.hotspot.domain.umengine.AssignmentFactory
                        .build(item.label, rows, now).map { it.state }
                    val evidence = if (rows.isEmpty() && !cur.packageName.isNullOrBlank()) {
                        SubscriptionEvidence.RUNNING
                    } else {
                        ps.mgtik.hotspot.domain.cleanup.SubscriptionEvidence.of(states, assignmentBulk.complete)
                    }
                    if (!evidence.allowsDelete) {
                        out[item.key] = ItemOutcome(OutcomeKind.SKIPPED_PROTECTED,
                            if (evidence == SubscriptionEvidence.UNKNOWN) "subscription evidence incomplete" else "valid subscription")
                    } else candidates += item
                }
            }
        }

        var adaptiveSize = 25
        var cursor = 0
        while (cursor < candidates.size) {
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            val chunk = candidates.subList(cursor, minOf(cursor + adaptiveSize, candidates.size)).toList()
            val ready = chunk.filter { item ->
                val current = users[item.key]
                when {
                    current == null -> {
                        out[item.key] = ItemOutcome(OutcomeKind.ALREADY_GONE)
                        false
                    }
                    else -> {
                        try {
                            archive(current)
                            true
                        } catch (e: CancellationException) {
                            // إلغاء العملية يجب أن يوقف الحذف قبل إرسال أي أمر للراوتر.
                            throw e
                        } catch (e: Exception) {
                            out[item.key] = ItemOutcome(OutcomeKind.FAILED, "archive failed; not deleted: ${e.message.orEmpty().take(120)}")
                            false
                        }
                    }
                }
            }
            if (ready.isEmpty()) {
                cursor += chunk.size
                continue
            }
            val startedAt = System.currentTimeMillis()
            val attempted = ArrayList<CleanupItem>()
            var lost = false
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                for ((i, item) in ready.withIndex()) {
                    try {
                        d.deleteUser(api, item.label)
                        attempted += item
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: RouterCommandRejected) {
                        out[item.key] = ItemOutcome(OutcomeKind.FAILED, e.routerMessage.take(160))
                    } catch (e: Exception) {
                        out[item.key] = ItemOutcome(OutcomeKind.UNVERIFIED, e.message.orEmpty().take(160))
                        for (j in i + 1 until ready.size) out[ready[j].key] = ItemOutcome(OutcomeKind.NOT_ATTEMPTED, "connection lost")
                        lost = true
                        break
                    }
                }
                if (attempted.isNotEmpty()) {
                    try {
                        val after = d.listUsers(api).map { it.name.lowercase() }.toHashSet()
                        attempted.forEach { item ->
                            out[item.key] = if (item.key !in after) ItemOutcome(OutcomeKind.DELETED)
                            else ItemOutcome(OutcomeKind.UNVERIFIED, "user still present after remove")
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        attempted.forEach { out[it.key] = ItemOutcome(OutcomeKind.UNVERIFIED, "verification failed: ${e.message.orEmpty().take(120)}") }
                        lost = true
                    }
                }
            }
            if (lost) {
                candidates.drop(cursor + chunk.size).forEach {
                    if (it.key !in out) out[it.key] = ItemOutcome(OutcomeKind.NOT_ATTEMPTED, "connection lost")
                }
                return true
            }
            cursor += chunk.size
            val elapsed = System.currentTimeMillis() - startedAt
            adaptiveSize = when {
                elapsed < 1_500L -> (adaptiveSize + 5).coerceAtMost(50)
                elapsed > 8_000L -> (adaptiveSize / 2).coerceAtLeast(5)
                else -> adaptiveSize
            }
        }
        return false
    }

    suspend fun deleteSessions(api: RouterApi, d: UserManDialect, items: List<CleanupItem>, out: MutableMap<String, ItemOutcome>): Boolean {
        val before = try {
            d.readSessionStates(api).associateBy { it.id }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            items.forEach { out[it.key] = ItemOutcome(OutcomeKind.FAILED, "session pre-check failed: ${e.message.orEmpty().take(120)}") }
            return e !is RouterCommandRejected
        }
        val toRemove = ArrayList<CleanupItem>()
        for (item in items) {
            val cur = before[item.rowId]
            when {
                cur == null -> out[item.key] = ItemOutcome(OutcomeKind.ALREADY_GONE)
                cur.isLive -> out[item.key] = ItemOutcome(OutcomeKind.SKIPPED_LIVE)
                !cur.username.equals(item.label, ignoreCase = true) -> out[item.key] = ItemOutcome(OutcomeKind.SKIPPED_CHANGED, "session row changed")
                else -> toRemove += item
            }
        }
        val attempted = ArrayList<CleanupItem>()
        var lost = false
        for ((i, item) in toRemove.withIndex()) {
            try {
                d.removeSession(api, item.rowId)
                attempted += item
            } catch (e: CancellationException) {
                throw e
            } catch (e: RouterCommandRejected) {
                out[item.key] = ItemOutcome(OutcomeKind.FAILED, e.routerMessage.take(160))
            } catch (e: Exception) {
                out[item.key] = ItemOutcome(OutcomeKind.UNVERIFIED, e.message.orEmpty().take(160))
                for (j in i + 1 until toRemove.size) out[toRemove[j].key] = ItemOutcome(OutcomeKind.NOT_ATTEMPTED, "connection lost")
                lost = true
                break
            }
        }
        if (attempted.isEmpty()) return lost
        // التحقق: لا يُعدّ الحذف ناجحاً إلا إذا غاب الصف فعلاً في قراءة ثانية
        try {
            val after = d.readSessionStates(api).map { it.id }.toSet()
            attempted.forEach {
                out[it.key] = if (it.rowId !in after) ItemOutcome(OutcomeKind.DELETED)
                else ItemOutcome(OutcomeKind.FAILED, "session still present after remove")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            attempted.forEach { out[it.key] = ItemOutcome(OutcomeKind.UNVERIFIED, "verification failed: ${e.message.orEmpty().take(120)}") }
            lost = true
        }
        return lost
    }
}
