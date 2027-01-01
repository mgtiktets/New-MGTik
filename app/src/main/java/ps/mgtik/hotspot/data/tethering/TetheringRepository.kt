package ps.mgtik.hotspot.data.tethering

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import ps.mgtik.hotspot.domain.tethering.PolicyTarget
import ps.mgtik.hotspot.domain.tethering.SuspicionLevel
import ps.mgtik.hotspot.domain.tethering.TetherAction
import ps.mgtik.hotspot.domain.tethering.UserRef
import ps.mgtik.hotspot.domain.tethering.TetherPolicy
import ps.mgtik.hotspot.domain.tethering.TetherSettings
import javax.inject.Inject
import javax.inject.Singleton

/** محلي فقط: لا اتصال بالراوتر ولا Firestore. */
@Singleton
class TetheringRepository @Inject constructor(
    database: MgtikTetheringDatabase,
    @ApplicationContext context: Context
) {
    private val dao = database.dao()
    private val prefs = context.getSharedPreferences("tethering_settings", Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(
        TetherSettings(
            enabled = prefs.getBoolean("enabled", true),
            defaultAction = runCatching { TetherAction.valueOf(prefs.getString("default", null)!!) }
                .getOrDefault(TetherAction.MONITOR),
            autoBlock = prefs.getBoolean("autoBlock", false),
            hops = prefs.getInt("hops", 0)
        )
    )
    val settings: StateFlow<TetherSettings> = _settings.asStateFlow()

    val policies = dao.policies().map { rows -> rows.mapNotNull(TetherMapper::toDomain) }
    val log = dao.log()
    val alerts = dao.alerts()

    fun saveSettings(value: TetherSettings) {
        prefs.edit().putBoolean("enabled", value.enabled).putString("default", value.defaultAction.name)
            .putBoolean("autoBlock", value.autoBlock).putInt("hops", value.hops).apply()
        _settings.value = value
    }

    suspend fun save(policy: TetherPolicy, kind: String) =
        dao.save(TetherMapper.toEntity(policy), TetherMapper.targets(policy), entry(policy, kind))

    suspend fun delete(policy: TetherPolicy) = dao.delete(policy.id, entry(policy, "DELETE"))

    /** المنتهية تُعطَّل وتُسجَّل مرة واحدة؛ فيعود أصحابها للسياسة الموروثة. */
    suspend fun expireDue(nowMs: Long): Boolean {
        val due = policies.first().filter { it.enabled && it.isExpired(nowMs) }
        due.forEach { save(it.copy(enabled = false), "EXPIRE") }
        return due.isNotEmpty()
    }

    suspend fun logSession(kind: String, user: UserRef) =
        dao.insertLog(TetherLogEntity(atMs = System.currentTimeMillis(), kind = kind, policyName = user.name, action = "", target = key(listOf(user))))

    /** لا يُعاد فتح حالة عولجت إلا بعد يوم. */
    suspend fun raise(alert: TetherAlertEntity) {
        val old = dao.alert(alert.id)
        if (old == null) dao.saveAlert(alert)
        else if (!old.handled) {
            val keepOld = SuspicionLevel.valueOf(old.level) > SuspicionLevel.valueOf(alert.level)
            dao.saveAlert(alert.copy(
                detectedAtMs = old.detectedAtMs,
                level = if (keepOld) old.level else alert.level,
                indicators = if (keepOld) old.indicators else alert.indicators
            ))
        }
        else if (alert.detectedAtMs - old.detectedAtMs > 86_400_000L) dao.saveAlert(alert)
    }

    suspend fun markHandled(id: String) = dao.markHandled(id)

    private fun entry(p: TetherPolicy, kind: String): TetherLogEntity {
        val users = when (val t = p.target) {
            is PolicyTarget.User -> listOf(t.user)
            is PolicyTarget.UserGroup -> t.users
            else -> emptyList()
        }
        return TetherLogEntity(atMs = System.currentTimeMillis(), kind = kind, policyName = p.name, action = p.action.name, target = key(users))
    }

    companion object {
        fun key(users: List<UserRef>) = users.joinToString("") { "|${it.source.name}:${it.name.lowercase()}|" }
    }
}
