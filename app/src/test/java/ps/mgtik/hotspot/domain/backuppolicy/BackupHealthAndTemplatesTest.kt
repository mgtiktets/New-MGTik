package ps.mgtik.hotspot.domain.backuppolicy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class BackupHealthAndTemplatesTest {
    private val zone = ZoneId.of("UTC")
    private val now = 1_800_000_000_000L
    private val day = 86_400_000L
    private fun input(
        policies: List<BackupPolicy> = emptyList(), last: Map<BackupDomain, Long> = mapOf(BackupDomain.USER_MANAGER to now, BackupDomain.ROUTER_CONFIG to now),
        free: Long? = 100L * 1024 * 1024, largest: Long = 1024 * 1024, ram: Boolean = false, device: Long? = 1L shl 30, local: Map<String, Boolean> = emptyMap()
    ) = HealthInput(now, zone, policies, last, free, largest, ram, device, local)
    private fun daily(id: String = "pabc12345") = BackupPolicy(id = id, name = "d", schedule = PolicySchedule(PolicyFrequency.DAILY), anchorMillis = now - 30 * day, lastDoneSlot = now)

    @Test fun noPolicy_suggestsOne_butDoesNotAlarm() {
        val a = BackupHealth.evaluate(input())
        assertEquals(listOf(AlertCode.NO_POLICY), a.map { it.code })
        assertEquals(AlertSeverity.INFO, a[0].severity)
    }

    @Test fun domainWithoutAnyBackup_isFlagged() {
        val a = BackupHealth.evaluate(input(policies = listOf(daily()), last = mapOf(BackupDomain.USER_MANAGER to now)))
        assertTrue(a.any { it.code == AlertCode.NO_BACKUP && it.subject == BackupDomain.ROUTER_CONFIG.name })
    }

    @Test fun staleBackup_relativeToScheduleInterval() {
        val p = daily()
        val fresh = BackupHealth.evaluate(input(listOf(p), last = mapOf(BackupDomain.USER_MANAGER to now - 2 * day, BackupDomain.ROUTER_CONFIG to now)))
        assertFalse(fresh.any { it.code == AlertCode.STALE_BACKUP })
        val stale = BackupHealth.evaluate(input(listOf(p), last = mapOf(BackupDomain.USER_MANAGER to now - 4 * day, BackupDomain.ROUTER_CONFIG to now)))
        assertTrue(stale.any { it.code == AlertCode.STALE_BACKUP && it.subject == BackupDomain.USER_MANAGER.name })
    }

    @Test fun failedAndPartialPolicies_areReported_andDisabledOnesIgnored() {
        val failed = daily("pfail00001").copy(lastStatus = PolicyRunStatus.FAILED, lastMessage = "x")
        val partial = daily("ppart00001").copy(lastStatus = PolicyRunStatus.PARTIAL)
        val off = daily("poff000001").copy(lastStatus = PolicyRunStatus.FAILED, enabled = false)
        val a = BackupHealth.evaluate(input(listOf(failed, partial, off)))
        assertTrue(a.any { it.code == AlertCode.POLICY_FAILED && it.subject == "pfail00001" && it.severity == AlertSeverity.ERROR })
        assertTrue(a.any { it.code == AlertCode.POLICY_PARTIAL && it.subject == "ppart00001" })
        assertFalse(a.any { it.subject == "poff000001" })
    }

    @Test fun overdueSlot_flaggedOnlyAfterGrace() {
        val p = daily().copy(lastDoneSlot = 0L, anchorMillis = now - 10 * day)
        // آخر موعد ≤ الآن موجود دائماً لجدول يومي؛ التأخر يُقاس عنه
        val slot = PolicyMath.pendingSlot(p, now, zone)!!
        val soon = BackupHealth.evaluate(input(listOf(p)).copy(now = slot + 30 * 60_000L))
        assertFalse(soon.any { it.code == AlertCode.POLICY_OVERDUE })
        val late = BackupHealth.evaluate(input(listOf(p)).copy(now = slot + 3 * 3_600_000L))
        assertTrue(late.any { it.code == AlertCode.POLICY_OVERDUE })
    }

    @Test fun spaceAndStorageAlerts() {
        val low = BackupHealth.evaluate(input(listOf(daily()), free = 3L * 1024 * 1024))
        assertTrue(low.any { it.code == AlertCode.ROUTER_LOW_SPACE && it.severity == AlertSeverity.ERROR })
        val tight = BackupHealth.evaluate(input(listOf(daily()), free = 10L * 1024 * 1024, largest = 20L * 1024 * 1024))
        assertTrue(tight.any { it.code == AlertCode.ROUTER_LOW_SPACE && it.severity == AlertSeverity.WARNING })
        val ram = BackupHealth.evaluate(input(listOf(daily()), ram = true, device = 10L * 1024 * 1024))
        assertTrue(ram.any { it.code == AlertCode.ROUTER_RAM_ONLY }); assertTrue(ram.any { it.code == AlertCode.DEVICE_LOW_SPACE })
    }

    @Test fun lostLocalFolder_isAnError() {
        val p = daily().copy(destinations = BackupDestinations(local = LocalDestination(true, "content://t", "x")))
        val a = BackupHealth.evaluate(input(listOf(p), local = mapOf("content://t" to false)))
        assertTrue(a.any { it.code == AlertCode.LOCAL_FOLDER_LOST && it.severity == AlertSeverity.ERROR })
        assertTrue(BackupHealth.evaluate(input(listOf(p), local = mapOf("content://t" to true))).none { it.code == AlertCode.LOCAL_FOLDER_LOST })
    }

    @Test fun alertsAreSortedBySeverityFirst() {
        val a = BackupHealth.evaluate(input(listOf(daily().copy(lastStatus = PolicyRunStatus.FAILED)), free = 1L))
        assertEquals(AlertSeverity.ERROR, a.first().severity)
    }

    @Test fun builtInTemplates_areValidPolicies_andCoverRequiredScenarios() {
        val ids = BackupTemplates.builtIn.map { it.id }.toSet()
        assertTrue(setOf(BackupTemplates.DAILY, BackupTemplates.WEEKLY, BackupTemplates.MONTHLY, BackupTemplates.PRE_CHANGE).all { it in ids })
        for (t in BackupTemplates.builtIn) {
            val p = BackupTemplates.toPolicy(t, "pabc12345", "n", now, BackupDestinations())
            val issues = PolicyValidation.validate(p, now, zone)
            assertTrue("${t.id} -> $issues", issues.isEmpty())
            assertEquals(now, p.anchorMillis); assertEquals(0L, p.lastDoneSlot)
        }
        assertEquals(PolicyFrequency.MANUAL, BackupTemplates.builtIn.first { it.id == BackupTemplates.PRE_CHANGE }.schedule.frequency)
    }

    @Test fun userTemplate_roundTripsFromPolicy_withoutRunState_andUpsertReplacesSameName() {
        val p = daily().copy(lastStatus = PolicyRunStatus.FAILED, attempts = 2, destinations = BackupDestinations(RouterDestination(storage = "flash", subfolder = "bk"), LocalDestination(true, "content://t", "x")))
        val t = BackupTemplates.fromPolicy(p, "u1", "  my tpl ")
        assertEquals("my tpl", t.name); assertFalse(t.builtIn)
        val q = BackupTemplates.toPolicy(t, "pnew000001", "copy", now, BackupDestinations())
        assertEquals(p.destinations, q.destinations)                    // وجهة القالب محفوظة
        assertNull(q.lastStatus); assertEquals(0, q.attempts)           // لا حالة تشغيل موروثة
        val list = BackupTemplates.upsert(listOf(t), t.copy(id = "u2", name = "MY TPL"))
        assertEquals(1, list.size); assertEquals("u2", list[0].id)
        assertEquals(0, BackupTemplates.remove(list, "u2").size)
    }
}

class BackupPolicyEventPlanTest {
    private fun run(trigger: PolicyTrigger, status: PolicyRunStatus) = PolicyRun("p", "n", 1, 2, 3, trigger, status)

    @Test fun onlyScheduledProblemsNotify() {
        assertTrue(BackupPolicyEventPlan.shouldNotify(run(PolicyTrigger.SCHEDULED, PolicyRunStatus.FAILED)))
        assertTrue(BackupPolicyEventPlan.shouldNotify(run(PolicyTrigger.SCHEDULED, PolicyRunStatus.PARTIAL)))
        assertTrue(BackupPolicyEventPlan.shouldNotify(run(PolicyTrigger.SCHEDULED, PolicyRunStatus.MISSED)))
        assertFalse(BackupPolicyEventPlan.shouldNotify(run(PolicyTrigger.SCHEDULED, PolicyRunStatus.SUCCESS)))       // النجاح الروتيني صامت
        assertFalse(BackupPolicyEventPlan.shouldNotify(run(PolicyTrigger.SCHEDULED, PolicyRunStatus.SKIPPED_OFFLINE))) // المؤجَّل ليس خطأ
        assertFalse(BackupPolicyEventPlan.shouldNotify(run(PolicyTrigger.MANUAL, PolicyRunStatus.FAILED)))            // اليدوي يرى نتيجته في الشاشة
    }
}
