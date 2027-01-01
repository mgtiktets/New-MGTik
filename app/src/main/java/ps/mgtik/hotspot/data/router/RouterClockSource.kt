package ps.mgtik.hotspot.data.router

import kotlinx.serialization.json.JsonObject
import ps.mgtik.hotspot.core.network.RouterApiException
import ps.mgtik.hotspot.core.network.RouterConnectionManager
import ps.mgtik.hotspot.core.network.RouterOpKind
import ps.mgtik.hotspot.core.network.printSingle
import ps.mgtik.hotspot.core.network.string
import ps.mgtik.hotspot.core.result.ApiError
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.data.userman.UmUnits
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import ps.mgtik.hotspot.domain.model.ClockSyncPlan
import ps.mgtik.hotspot.domain.model.ClockSyncResult
import ps.mgtik.hotspot.domain.model.RouterClockHealth
import ps.mgtik.hotspot.domain.model.RouterClockReading
import ps.mgtik.hotspot.domain.repository.IRouterStateManager
import javax.inject.Inject
import javax.inject.Singleton

/**
 * قراءة ساعة الراوتر (`/system/clock`، قراءة فقط) عبر اتصال RouterOS المركزي نفسه ([RouterConnectionManager]):
 * لا اتصال إضافي ولا خدمة مستقلة، وطلب واحد خفيف بمهلة PROBE. لا يُكتب شيء على الراوتر إطلاقاً.
 *
 * الكتابة ([sync]) أمر واحد `/system/clock/set` (date+time معاً في أمر واحد فلا يقع سباق منتصف الليل) على الاتصال المركزي نفسه.
 *
 * الصيغ: RouterOS 6 يعيد التاريخ `jan/02/2026`، وRouterOS 7 `2026-01-02`؛ والمحلل المشترك [UmUnits.parseRouterDateTime] يفهم الاثنتين.
 */
@Singleton
class RouterClockSource @Inject constructor(
    private val connectionManager: RouterConnectionManager,
    private val routerState: IRouterStateManager
) {
    suspend fun read(): AppResult<RouterClockReading> {
        val config = routerState.status.value.config.takeIf { it.host.isNotBlank() }
            ?: return AppResult.Error(ApiError.routerNotConfigured())
        return connectionManager.execute(config, kind = RouterOpKind.PROBE) { api ->
            parse(api.printSingle(PATH), phoneNowSeconds = System.currentTimeMillis() / 1000, assumedOffsetSeconds = phoneOffsetSeconds())
        }
    }

    /**
     * ضبط ساعة الراوتر على وقت الهاتف بدقة ثانية (لا يمس المنطقة الزمنية ولا أي إعداد آخر):
     *  1. قراءة وقياس زمن الذهاب والإياب (RTT) من القراءة نفسها، وتحديد صيغة التاريخ التي يعرضها الراوتر (v6/v7).
     *  2. الوقت الجداري المكتوب = وقت الهاتف (UTC) + gmt-offset الراوتر؛ وإن لم يعرضه الراوتر (v6 manual) فمنطقة الهاتف.
     *  3. تعويض التأخير: ننتظر حتى يصل الأمر إلى الراوتر عند حدّ الثانية التالي تماماً (إرسال عند الحدّ − RTT/2).
     *  4. تحقق بقراءة مستقلة؛ فإن تجاوز الفرق [ClockSyncPlan.TOLERANCE_SECONDS] تُعاد المحاولة مرة واحدة فقط ثم يُبلَّغ الفرق الفعلي.
     *  5. قراءة حالة عميل NTP (للعلم فقط، لا تعديل): إن كان مفعّلاً قد يعيد ضبط الوقت بنفسه.
     */
    suspend fun sync(): AppResult<ClockSyncResult> {
        val config = routerState.status.value.config.takeIf { it.host.isNotBlank() }
            ?: return AppResult.Error(ApiError.routerNotConfigured())
        return connectionManager.execute(config, kind = RouterOpKind.STANDARD) { api ->
            val phoneOffset = phoneOffsetSeconds()
            val n0 = System.nanoTime()
            val row = api.printSingle(PATH)
            val rttMs = (System.nanoTime() - n0) / 1_000_000
            val before = parse(row, System.currentTimeMillis() / 1000, phoneOffset)
            val style = ClockSyncPlan.detectStyle(row.string("date"))
            val offset = before.gmtOffsetSeconds ?: phoneOffset

            val ntp = readNtpEnabled(api)
            writeAligned(api, style, offset, rttMs / 2)
            var verify = verifyRead(api, phoneOffset)
            var retried = false
            if (verify.reading.driftSeconds?.let { kotlin.math.abs(it) > ClockSyncPlan.TOLERANCE_SECONDS } != false) {
                retried = true
                writeAligned(api, style, verify.reading.gmtOffsetSeconds ?: offset, verify.rttMs / 2)
                verify = verifyRead(api, phoneOffset)
            }
            ClockSyncResult(before, verify.reading, verify.reading.driftSeconds, retried, ntp)
        }
    }

    private class Verify(val reading: ps.mgtik.hotspot.domain.model.RouterClockReading, val rttMs: Long)

    private suspend fun verifyRead(api: ps.mgtik.hotspot.core.network.RouterApi, phoneOffset: Int): Verify {
        val n0 = System.nanoTime()
        val t0 = System.currentTimeMillis()
        val row = api.printSingle(PATH)
        val rttMs = (System.nanoTime() - n0) / 1_000_000
        // الراوتر يجيب بوقت لحظة المعالجة (منتصف الرحلة) فنقارنه بوقت الهاتف عند المنتصف لا عند وصول الرد
        val mid = (t0 + rttMs / 2) / 1000
        return Verify(parse(row, mid, phoneOffset), rttMs)
    }

    private suspend fun writeAligned(api: ps.mgtik.hotspot.core.network.RouterApi, style: ps.mgtik.hotspot.domain.model.RouterDateStyle, offset: Int, oneWayMs: Long) {
        val oneWay = oneWayMs.coerceIn(0L, ClockSyncPlan.MAX_ONE_WAY_MS)
        val now = System.currentTimeMillis()
        val target = ClockSyncPlan.targetEpochSecond(now, oneWay)
        delay(ClockSyncPlan.waitBeforeSendMs(now, oneWay))
        val wall = ClockSyncPlan.wallFor(target, offset)
        api.setSingle(PATH, mapOf("date" to ClockSyncPlan.formatDate(wall, style), "time" to ClockSyncPlan.formatTime(wall)))
    }

    private suspend fun readNtpEnabled(api: ps.mgtik.hotspot.core.network.RouterApi): Boolean? = try {
        api.printSingle("/system/ntp/client").string("enabled")?.trim()?.lowercase()?.let { it == "true" || it == "yes" }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    internal companion object {
        private const val PATH = "/system/clock"

        /** فرق منطقة الهاتف الآن عن UTC بالثواني (يراعي التوقيت الصيفي). */
        fun phoneOffsetSeconds(nowMs: Long = System.currentTimeMillis()): Int = java.util.TimeZone.getDefault().getOffset(nowMs) / 1000

        private val OFFSET = Regex("^([+-])(\\d{1,2}):?(\\d{2})(?::?(\\d{2}))?$")

        /** «+02:00» أو «-0530» أو «+02:00:00» ← ثوانٍ؛ null = صيغة غير مفهومة (أو قيمة فارغة). */
        fun parseOffsetSeconds(raw: String?): Int? {
            val m = OFFSET.find(raw?.trim().orEmpty()) ?: return null
            val sign = if (m.groupValues[1] == "-") -1 else 1
            val h = m.groupValues[2].toInt()
            val min = m.groupValues[3].toInt()
            val s = m.groupValues[4].ifEmpty { "0" }.toInt()
            if (h > 18 || min > 59 || s > 59) return null
            return sign * (h * 3600 + min * 60 + s)
        }

        fun parse(row: JsonObject, phoneNowSeconds: Long, assumedOffsetSeconds: Int? = null): RouterClockReading {
            val date = row.string("date").orEmpty().trim()
            val time = row.string("time").orEmpty().trim()
            val wall = UmUnits.parseRouterDateTime("$date $time")
                ?: throw RouterApiException(ApiError.httpError(200, "Unrecognised /system/clock format (date='${date.take(24)}', time='${time.take(16)}')"))
            val offset = parseOffsetSeconds(row.string("gmt-offset"))
            // بلا gmt-offset (v6 manual): الوقت الجداري يُفترض بمنطقة الهاتف إن أُعطي افتراض؛ يُعلَّم في القراءة ولا يُقدَّم كقياس
            val effective = offset ?: assumedOffsetSeconds
            val drift = effective?.let { (wall - it) - phoneNowSeconds }
            val year = java.time.LocalDateTime.ofEpochSecond(wall, 0, java.time.ZoneOffset.UTC).year
            val health = when {
                year < RouterClockReading.MIN_PLAUSIBLE_YEAR -> RouterClockHealth.NOT_SET
                drift != null && kotlin.math.abs(drift) > RouterClockReading.DRIFT_THRESHOLD_SECONDS -> RouterClockHealth.DRIFT
                else -> RouterClockHealth.OK
            }
            return RouterClockReading(
                wallSeconds = wall,
                timeZoneName = row.string("time-zone-name")?.trim()?.takeIf { it.isNotEmpty() },
                gmtOffsetSeconds = offset,
                health = health,
                driftSeconds = drift,
                offsetAssumed = offset == null && assumedOffsetSeconds != null
            )
        }
    }
}
