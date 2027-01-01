package ps.mgtik.hotspot.data.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.data.local.entity.UserArchiveSnapshotEntity
import ps.mgtik.hotspot.domain.model.ArchiveType
import ps.mgtik.hotspot.domain.model.ArchiveUsage
import ps.mgtik.hotspot.domain.model.ArchiveUsageSource
import ps.mgtik.hotspot.domain.model.LocalUserRecord
import ps.mgtik.hotspot.domain.model.RouterDisableState
import ps.mgtik.hotspot.domain.model.RouterUserSnapshot
import ps.mgtik.hotspot.domain.model.UserOrigin

class UserArchiveSnapshotEntityTest {

    private val record = LocalUserRecord(
        recordUuid = "u1", routerUsername = "card001", ownerId = "o1", origin = UserOrigin.GENERATED,
        batchId = "b1", createdAt = "2026-10-01T08:00:00.000Z", updatedAt = "2026-11-01T10:00:00.000Z",
        limitUptimeSeconds = 3_600L, limitTransferBytes = 1_073_741_824L
    )

    private val router = RouterUserSnapshot(
        password = "secret", profile = "daily", comment = "c", disabled = false,
        limitUptimeSeconds = 3_600L, limitTransferBytes = 1_073_741_824L,
        usedDownloadBytes = 300L, usedUploadBytes = 100L, usedUptimeSeconds = 1_200L, usedBytes = 400L,
        totalUptimeSeconds = 7_200L, totalBytes = 2_000L,
        usageIsAllTime = true, limitationNames = listOf("lim-a", "lim-b"), packageResolved = true
    )

    private fun create(usage: ArchiveUsage, state: RouterDisableState = RouterDisableState.DISABLED, finalized: Boolean = false) =
        UserArchiveSnapshotEntity.create(
            record = record, ownerName = "وكيل أ", reason = "expired", archivedBy = "admin-1",
            archivedAt = 1796731200000L /* 2026-12-08T12:00:00.000Z */, routerState = state, routerHost = "10.0.0.1",
            usage = usage, finalized = finalized
        )

    @Test
    fun `snapshot keeps record data and usage statistics and round trips to the domain`() {
        val e = create(ArchiveUsage(router, 1_700_000_000_000L, ArchiveUsageSource.LIVE))
        val d = e.toDomain()

        assertEquals("u1", d.archiveId)
        assertEquals("u1", d.originalRecordUuid)
        assertEquals("card001", d.routerUsername)
        assertEquals("expired", d.reason)
        assertEquals("admin-1", d.archivedBy)
        assertEquals(ArchiveType.DISABLED, d.archiveType)
        assertEquals("o1", d.administrativeSnapshot["ownerId"])
        assertEquals("وكيل أ", d.administrativeSnapshot["ownerName"])
        assertEquals("b1", d.administrativeSnapshot["batchId"])
        assertEquals("3600", d.administrativeSnapshot["limitUptimeSeconds"])
        assertEquals("disabled", d.administrativeSnapshot["routerState"])
        assertEquals("10.0.0.1", d.administrativeSnapshot["routerHost"])

        assertEquals(ArchiveUsageSource.LIVE, d.usage.source)
        assertEquals(1_700_000_000_000L, d.usage.capturedAtMillis)
        val s = d.usage.snapshot!!
        assertEquals("daily", s.profile)
        assertEquals(400L, s.usedBytes)
        assertEquals(1_200L, s.usedUptimeSeconds)
        assertEquals(2_000L, s.totalBytes)
        assertEquals(listOf("lim-a", "lim-b"), s.limitationNames)
        assertTrue(s.usageIsAllTime)
        assertTrue(s.packageResolved)
    }

    @Test
    fun `the router password is never stored`() {
        val d = create(ArchiveUsage(router, 1L, ArchiveUsageSource.CACHED)).toDomain()
        assertNull(d.usage.snapshot!!.password)
    }

    @Test
    fun `unavailable usage stays unavailable and shows no default values`() {
        val e = create(ArchiveUsage.UNAVAILABLE)
        assertEquals(ArchiveUsageSource.UNAVAILABLE.name, e.usageSource)
        assertNull(e.usageUsedBytes)
        assertNull(e.usageDisabled)
        val d = e.toDomain()
        assertEquals(ArchiveUsageSource.UNAVAILABLE, d.usage.source)
        assertNull(d.usage.snapshot)
    }

    @Test
    fun `a user missing from the router is archived as MISSING`() {
        val d = create(ArchiveUsage.UNAVAILABLE, RouterDisableState.ABSENT).toDomain()
        assertEquals(ArchiveType.MISSING, d.archiveType)
        assertEquals("absent", d.administrativeSnapshot["routerState"])
    }

    @Test
    fun `the archive id equals the record id so a re-run replaces the row instead of duplicating it`() {
        assertEquals(create(ArchiveUsage.UNAVAILABLE).archiveId, create(ArchiveUsage(router, 1L, ArchiveUsageSource.LIVE)).archiveId)
    }

    @Test
    fun `a new snapshot is not finalized until the active record is confirmed removed`() {
        assertFalse(create(ArchiveUsage.UNAVAILABLE).finalized)
        assertTrue(create(ArchiveUsage.UNAVAILABLE, finalized = true).finalized)
    }

    @Test
    fun `unknown stored archive type falls back to disabled (the safe, verified state)`() {
        assertEquals(ArchiveType.DISABLED, create(ArchiveUsage.UNAVAILABLE).copy(archiveType = "weird").toDomain().archiveType)
    }
}
