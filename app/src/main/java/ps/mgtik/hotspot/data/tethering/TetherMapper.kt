package ps.mgtik.hotspot.data.tethering

import ps.mgtik.hotspot.domain.tethering.*

/** صف تالف أو من إصدار أحدث يُتجاهل (null) بدل تخمين قرار. */
object TetherMapper {
    fun toDomain(row: PolicyWithTargets): TetherPolicy? = runCatching {
        val p = row.policy
        val users = row.targets.map { UserRef(AccountSource.valueOf(it.source), it.name) }
        val profiles = row.targets.map { ProfileRef(AccountSource.valueOf(it.source), it.name) }
        val target = when (ScopeLevel.valueOf(p.level)) {
            ScopeLevel.GLOBAL -> PolicyTarget.Everyone
            ScopeLevel.SOURCE -> PolicyTarget.Source(AccountSource.valueOf(p.source!!))
            ScopeLevel.PROFILE -> PolicyTarget.Profile(profiles.single())
            ScopeLevel.PROFILE_GROUP -> PolicyTarget.ProfileGroup(profiles)
            ScopeLevel.USER -> PolicyTarget.User(users.single())
            ScopeLevel.USER_GROUP -> PolicyTarget.UserGroup(users)
        }
        TetherPolicy(p.id, p.name, target, TetherAction.valueOf(p.action), p.sortOrder, p.enabled, p.createdAtMs, p.expiresAtMs, p.note)
    }.getOrNull()

    fun toEntity(p: TetherPolicy) = TetherPolicyEntity(
        p.id, p.name, p.target.level.name, (p.target as? PolicyTarget.Source)?.source?.name,
        p.action.name, p.order, p.enabled, p.createdAtMs, p.expiresAtMs, p.note
    )

    fun targets(p: TetherPolicy): List<TetherTargetEntity> {
        val refs = when (val t = p.target) {
            PolicyTarget.Everyone, is PolicyTarget.Source -> emptyList()
            is PolicyTarget.Profile -> listOf(t.profile.source to t.profile.name)
            is PolicyTarget.ProfileGroup -> t.profiles.map { it.source to it.name }
            is PolicyTarget.User -> listOf(t.user.source to t.user.name)
            is PolicyTarget.UserGroup -> t.users.map { it.source to it.name }
        }
        return refs.map { (source, name) -> TetherTargetEntity(p.id, source.name, name) }
    }
}
