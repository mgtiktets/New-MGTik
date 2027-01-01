package ps.mgtik.hotspot.data.dbbackup

import org.junit.Test
import ps.mgtik.hotspot.domain.dbbackup.*
import java.time.*


val Z: ZoneId = ZoneId.of("Asia/Hebron")
fun ms(y:Int,mo:Int,d:Int,h:Int,mi:Int)=ZonedDateTime.of(y,mo,d,h,mi,0,0,Z).toInstant().toEpochMilli()
fun rec(id:String,t:Long,st:BackupStatus=BackupStatus.READY,sz:Long=1_000_000,ty:BackupType=BackupType.SCHEDULED)=BackupRecord(id,id,t,ty,st,sizeBytes=sz)

class DbBackupRulesTest {
    @Test fun schedule_naming_retention_compat() {

    val anchor = ms(2026,11,1,0,0)
    val s = BackupSettings(autoEnabled=true, frequency=Frequency.DAILY, hour=3, minute=0, anchorMillis=anchor)
    // daily: now 02:00 -> latest is yesterday 03:00; now 04:00 -> today 03:00
    check(ScheduleMath.latestSlotAtOrBefore(s, ms(2026,11,27,2,0), Z)==ms(2026,11,26,3,0))
    check(ScheduleMath.latestSlotAtOrBefore(s, ms(2026,11,27,4,0), Z)==ms(2026,11,27,3,0))
    check(ScheduleMath.nextSlotAfter(s, ms(2026,11,27,3,0), Z)==ms(2026,11,28,3,0))
    check(ScheduleMath.nextSlotAfter(s, ms(2026,11,27,2,59), Z)==ms(2026,11,27,3,0))
    // before anchor: nothing
    check(ScheduleMath.latestSlotAtOrBefore(s.copy(anchorMillis=ms(2026,11,27,5,0)), ms(2026,11,27,4,0), Z)==null)
    // disabled
    check(ScheduleMath.latestSlotAtOrBefore(s.copy(autoEnabled=false), ms(2026,11,27,4,0), Z)==null)
    // pending: not done -> slot; done -> null; dedupe key stable
    val slot = ScheduleMath.pendingSlot(s, null, ms(2026,11,27,4,0), Z)!!
    check(ScheduleMath.pendingSlot(s, slot, ms(2026,11,27,4,0), Z)==null)
    check(ScheduleMath.slotKey(slot)==ScheduleMath.slotKey(ms(2026,11,27,3,0)))
    // missed: app off for 3 days -> pending is only the latest, count of missed = 3
    val last = ms(2026,11,24,3,0)
    check(ScheduleMath.pendingSlot(s, last, ms(2026,11,27,4,0), Z)==ms(2026,11,27,3,0))
    check(ScheduleMath.countSlots(s, last, ms(2026,11,27,4,0), Z)==3)
    // weekly: Friday(5) 03:00; 2026-11-27 is Friday
    val w = s.copy(frequency=Frequency.WEEKLY, weekday=5)
    check(ZonedDateTime.of(2026,11,27,0,0,0,0,Z).dayOfWeek.value==5)
    check(ScheduleMath.latestSlotAtOrBefore(w, ms(2026,11,27,2,0), Z)==ms(2026,11,20,3,0))
    check(ScheduleMath.nextSlotAfter(w, ms(2026,11,27,3,0), Z)==ms(2026,12,4,3,0))
    // custom 6h from anchor
    val c = s.copy(frequency=Frequency.CUSTOM, customIntervalHours=6, anchorMillis=ms(2026,11,27,1,0))
    check(ScheduleMath.latestSlotAtOrBefore(c, ms(2026,11,27,8,0), Z)==ms(2026,11,27,7,0))
    check(ScheduleMath.nextSlotAfter(c, ms(2026,11,27,7,0), Z)==ms(2026,11,27,13,0))
    check(ScheduleMath.latestSlotAtOrBefore(c, ms(2026,11,27,0,30), Z)==null)

    // naming
    val n = BackupNaming.build("um-{host}-{type}-{date}-{time}", "192.168.88.1", BackupType.MANUAL, ZonedDateTime.of(2026,11,27,9,5,7,0,Z))
    check(n=="um-192-168-88-1-manual-20261127-090507") { n }
    check(BackupNaming.sanitize("../../etc/passwd; rm -rf")=="etc-passwd-rm--rf")
    check(BackupNaming.sanitize("???")=="um-backup")
    check(BackupNaming.unique("a", listOf("A","a-2"))=="a-3")
    check(BackupNaming.build("{host}","x".repeat(200),BackupType.MANUAL,ZonedDateTime.now(Z)).length<=BackupNaming.MAX_LEN)

    // retention: count 2 keeps newest 2; newest READY always protected even with count 1 + tiny storage
    val now = ms(2026,11,27,12,0)
    val rs = (1..5).map { rec("r$it", ms(2026,11,20+it,3,0)) }
    val v = RetentionRules.select(rs, BackupSettings(retentionCount=2), now).map{it.id}.toSet()
    check(v==setOf("r1","r2","r3")) { v.toString() }
    val tiny = BackupSettings(retentionCount=1, maxStorageMb=10).copy()
    val big = (1..3).map { rec("b$it", ms(2026,11,20+it,3,0), sz=20L*1024*1024) }
    val v2 = RetentionRules.select(big, tiny, now).map{it.id}.toSet()
    check("b3" !in v2 && v2.isNotEmpty()) { v2.toString() }
    // uploaded never auto-deleted; running untouched; autoCleanup off -> nothing
    val up = listOf(rec("u1", ms(2026,1,1,0,0), ty=BackupType.UPLOADED), rec("m1", ms(2026,11,26,0,0)), rec("run", ms(2026,1,1,0,0), BackupStatus.RUNNING))
    check(RetentionRules.select(up, BackupSettings(retentionCount=1), now).isEmpty())
    check(RetentionRules.select(rs, BackupSettings(autoCleanup=false, retentionCount=1), now).isEmpty())
    // failed expired removed
    check(RetentionRules.select(listOf(rec("f", ms(2026,11,1,0,0), BackupStatus.FAILED)), BackupSettings(), now).map{it.id}==listOf("f"))

    // compat
    fun probe(g:UmGen, free:Long?=10_000_000, ver:String="7.14") = RouterProbe(g, ver, "h", UmDbInfo(freeDiskBytes=free), UmDbCapabilities.forGeneration(g))
    val r = rec("x", now).copy(generation=UmGen.V7, routerOsVersion="7.14")
    check(CompatRules.checkRestore(r, probe(UmGen.V7)) is RestoreCheck.Ok)
    check((CompatRules.checkRestore(r, probe(UmGen.V6)) as RestoreCheck.Blocked).code==DbErr.INCOMPATIBLE)
    check((CompatRules.checkRestore(r.copy(integrity=IntegrityState.CORRUPT), probe(UmGen.V7)) as RestoreCheck.Blocked).code==DbErr.CORRUPT)
    check((CompatRules.checkRestore(r, probe(UmGen.V7, free=1_500_000)) as RestoreCheck.Blocked).code==DbErr.NO_SPACE_ROUTER)
    check((CompatRules.checkRestore(r.copy(status=BackupStatus.FAILED), probe(UmGen.V7)) as RestoreCheck.Blocked).code==DbErr.NOT_FOUND)
    val warn = CompatRules.checkRestore(r, probe(UmGen.V7, ver="7.16")) as RestoreCheck.Ok
    check(warn.warnings.contains("routeros-version-differs"))
    check(!UmDbCapabilities.forGeneration(UmGen.V7).canRebuild && !UmDbCapabilities.forGeneration(UmGen.V6).canOptimize)
        }
}
