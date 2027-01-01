package ps.mgtik.hotspot.domain.tethering

/** دالة خالصة: النتيجة لا تعتمد على ترتيب تحميل السياسات. */
object PolicyResolver {

    internal val precedence: Comparator<TetherPolicy> =
        compareByDescending<TetherPolicy> { it.target.level.rank }
            .thenBy { it.order }
            .thenByDescending { it.createdAtMs }
            .thenBy { it.id }

    fun resolve(
        subject: TetherSubject,
        policies: List<TetherPolicy>,
        settings: TetherSettings,
        nowMs: Long
    ): EffectiveDecision {
        if (!settings.enabled) return EffectiveDecision(TetherAction.EXCLUDE, null, emptyList(), featureDisabled = true)
        val active = policies.filter { it.enabled && !it.isExpired(nowMs) }
        val matching = active.filter { applies(it.target, subject) }.sortedWith(precedence)
        val winner = matching.firstOrNull()
        val profileUnknown = subject.profile == null &&
            (winner == null || winner.target.level.rank <= ScopeLevel.PROFILE.rank) &&
            active.any { targetsProfilesOf(it.target, subject.user.source) }
        // لا نطبّق BLOCK أو EXCLUDE موروثاً عندما قد توجد سياسة أكثر تخصيصاً للبروفايل
        // ولا نستطيع قراءة البروفايل من الراوتر. نواصل الرصد فقط إلى أن تصبح الهوية كاملة.
        val unresolvedProfilePolicy = profileUnknown &&
            (winner == null || winner.target.level.rank <= ScopeLevel.PROFILE.rank)
        return EffectiveDecision(
            action = if (unresolvedProfilePolicy) TetherAction.MONITOR else winner?.action ?: settings.defaultAction,
            winner = winner,
            overridden = matching.drop(1),
            profileUnknown = profileUnknown
        )
    }

    private fun applies(target: PolicyTarget, subject: TetherSubject): Boolean {
        val profile = subject.profile?.let { ProfileRef(subject.user.source, it) }
        return when (target) {
            PolicyTarget.Everyone -> true
            is PolicyTarget.Source -> target.source == subject.user.source
            is PolicyTarget.Profile -> profile != null && target.profile.matches(profile)
            is PolicyTarget.ProfileGroup -> profile != null && target.profiles.any { it.matches(profile) }
            is PolicyTarget.User -> target.user.matches(subject.user)
            is PolicyTarget.UserGroup -> target.users.any { it.matches(subject.user) }
        }
    }

    private fun targetsProfilesOf(target: PolicyTarget, source: AccountSource) = when (target) {
        is PolicyTarget.Profile -> target.profile.source == source
        is PolicyTarget.ProfileGroup -> target.profiles.any { it.source == source }
        else -> false
    }
}
