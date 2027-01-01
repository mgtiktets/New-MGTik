package ps.mgtik.hotspot.domain.usage

import java.math.BigInteger

/**
 * UsageBucketing - توزيع استهلاك فترة جمع [fromMs, toMs) على خانات الساعة واليوم بتوقيت الراوتر (إزاحة ثابتة بالثواني) (دالة نقية).
 *
 *  - الساعة تبدأ من الدقيقة صفر بتوقيت الراوتر، واليوم يبدأ منتصف الليل بتوقيته. الإزاحة تشمل المناطق ذات الإزاحات الجزئية.
 *  - فترة سليمة: الاستهلاك يُوزَّع على الساعات المتداخلة بنسبة مدة كل جزء (مجموع الأجزاء = الفرق تماماً بلا فقد ولا زيادة)،
 *    ومجموع ساعات اليوم = استهلاك اليوم لأن نفس الأجزاء تُجمَّع يومياً.
 *  - **فجوة** (انقطاع جمع أطول من المسموح): الاستهلاك المتراكم خلالها لا يُوزَّع عشوائياً على ساعات سابقة؛ يُسجَّل كتلة واحدة في ساعة/يوم لحظة
 *    اكتشافه، وتُعلَّم كل خانة تقاطع الفجوة بزمن «غير مرصود» فتظهر ناقصة لا صفراً.
 *  - الفترة بلا استهلاك تُسجّل زمن رصد فقط (الصفر الحقيقي ≠ المفقود).
 */
object UsageBucketing {
    private const val HOUR_MS = 3_600_000L
    private const val DAY_MS = 86_400_000L

    fun hourStartEpochSec(epochMs: Long, offsetSeconds: Long): Long {
        val localSec = Math.floorDiv(epochMs, 1000L) + offsetSeconds
        return Math.floorDiv(localSec, 3600L) * 3600L - offsetSeconds
    }

    fun localDay(epochMs: Long, offsetSeconds: Long): Long =
        Math.floorDiv(Math.floorDiv(epochMs, 1000L) + offsetSeconds, 86_400L)

    /** بداية اليوم المحلي (رقم اليوم) كـ epoch ms UTC. */
    fun dayStartMs(day: Long, offsetSeconds: Long): Long = (day * 86_400L - offsetSeconds) * 1000L

    fun distribute(fromMs: Long, toMs: Long, delta: UsageDelta, offsetSeconds: Long, gap: Boolean): List<BucketIncrement> {
        if (toMs <= fromMs) return emptyList()
        val acc = LinkedHashMap<Pair<BucketKind, Long>, LongArray>() // [down, up, observed, unobserved]
        fun bump(kind: BucketKind, bucket: Long, d: Long, u: Long, obs: Long, unobs: Long) {
            val a = acc.getOrPut(kind to bucket) { LongArray(4) }
            a[0] += d; a[1] += u; a[2] += obs; a[3] += unobs
        }

        // أجزاء الفترة على حدود الساعات المحلية
        val pieces = ArrayList<Pair<Long, Long>>() // (hourStartMs, pieceMs)
        var cursor = fromMs
        while (cursor < toMs) {
            val hStart = hourStartEpochSec(cursor, offsetSeconds) * 1000L
            val hEnd = hStart + HOUR_MS
            val end = minOf(hEnd, toMs)
            pieces += hStart to (end - cursor)
            cursor = end
        }
        val total = toMs - fromMs

        if (gap) {
            // كتلة واحدة في ساعة ويوم لحظة الاكتشاف؛ كل الأجزاء غير مرصودة
            val lastHour = pieces.last().first / 1000L
            for ((hStartMs, ms) in pieces) {
                val isLast = hStartMs / 1000L == lastHour
                bump(BucketKind.HOUR, hStartMs / 1000L, if (isLast) delta.downloadBytes else 0, if (isLast) delta.uploadBytes else 0, 0, ms)
            }
            val dayPieces = splitByDay(fromMs, toMs, offsetSeconds)
            val lastDay = dayPieces.last().first
            for ((day, ms) in dayPieces) {
                val isLast = day == lastDay
                bump(BucketKind.DAY, day, if (isLast) delta.downloadBytes else 0, if (isLast) delta.uploadBytes else 0, 0, ms)
            }
        } else {
            val downShares = share(delta.downloadBytes, pieces.map { it.second }, total)
            val upShares = share(delta.uploadBytes, pieces.map { it.second }, total)
            pieces.forEachIndexed { i, (hStartMs, ms) ->
                bump(BucketKind.HOUR, hStartMs / 1000L, downShares[i], upShares[i], ms, 0)
                // اليوم يُحسب من نفس الجزء (منتصف جزء الساعة) فمجموع الساعات = اليوم بالضبط
                val day = localDay(hStartMs, offsetSeconds)
                bump(BucketKind.DAY, day, downShares[i], upShares[i], ms, 0)
            }
        }
        return acc.map { (k, a) -> BucketIncrement(k.first, k.second, a[0], a[1], a[2], a[3]) }
    }

    private fun splitByDay(fromMs: Long, toMs: Long, offsetSeconds: Long): List<Pair<Long, Long>> {
        val out = ArrayList<Pair<Long, Long>>()
        var cursor = fromMs
        while (cursor < toMs) {
            val day = localDay(cursor, offsetSeconds)
            val end = minOf(dayStartMs(day, offsetSeconds) + DAY_MS, toMs)
            out += day to (end - cursor)
            cursor = end
        }
        return out
    }

    /** يقسّم [bytes] بنسبة المدد بأعداد صحيحة؛ الباقي كله على الجزء الأخير فالمجموع = [bytes] تماماً. */
    internal fun share(bytes: Long, weights: List<Long>, totalWeight: Long): LongArray {
        val out = LongArray(weights.size)
        if (bytes == 0L || totalWeight <= 0L) return out
        var used = 0L
        for (i in 0 until weights.size - 1) {
            out[i] = BigInteger.valueOf(bytes).multiply(BigInteger.valueOf(weights[i])).divide(BigInteger.valueOf(totalWeight)).toLong()
            used += out[i]
        }
        out[weights.size - 1] = bytes - used
        return out
    }
}
