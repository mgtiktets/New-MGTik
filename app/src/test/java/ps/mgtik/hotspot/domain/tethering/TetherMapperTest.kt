package ps.mgtik.hotspot.domain.tethering

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import ps.mgtik.hotspot.data.tethering.PolicyWithTargets
import ps.mgtik.hotspot.data.tethering.TetherMapper

class TetherMapperTest {
    private fun row(p: TetherPolicy) = PolicyWithTargets(TetherMapper.toEntity(p), TetherMapper.targets(p))

    @Test fun everyTargetKindRoundTrips() {
        val u = UserRef(AccountSource.USER_MANAGER, "a")
        val pr = ProfileRef(AccountSource.HOTSPOT, "vip")
        listOf(
            PolicyTarget.Everyone, PolicyTarget.Source(AccountSource.HOTSPOT),
            PolicyTarget.Profile(pr), PolicyTarget.ProfileGroup(listOf(pr, pr.copy(name = "eco"))),
            PolicyTarget.User(u), PolicyTarget.UserGroup(listOf(u, u.copy(name = "b")))
        ).forEach { target ->
            val p = TetherPolicy("id", "n", target, TetherAction.BLOCK, 3, false, 5, 9, "x")
            assertEquals(p, TetherMapper.toDomain(row(p)))
        }
    }

    @Test fun corruptRowIsIgnored() {
        val good = row(TetherPolicy("id", "n", PolicyTarget.Everyone, TetherAction.BLOCK))
        assertNull(TetherMapper.toDomain(good.copy(policy = good.policy.copy(action = "???"))))
    }
}
