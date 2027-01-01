package ps.mgtik.hotspot.domain.network

import java.io.ByteArrayOutputStream

/** منطق نقي لفحص DNS ولنسبة اختبار السرعة إلى مزود. */
object DnsPacket {
    /** استعلام A واحد مع طلب التكرار (RD). */
    fun query(id: Int, name: String): ByteArray {
        val out = ByteArrayOutputStream()
        fun short(v: Int) { out.write(v shr 8 and 0xFF); out.write(v and 0xFF) }
        short(id); short(0x0100); short(1); short(0); short(0); short(0)
        name.trim('.').split('.').forEach { label ->
            require(label.length in 1..63) { "bad label" }
            out.write(label.length); out.write(label.toByteArray(Charsets.US_ASCII))
        }
        out.write(0); short(1); short(1)
        return out.toByteArray()
    }

    /** رمز الرد (rcode)، أو null إن لم يكن رداً على [id]. */
    fun responseCode(id: Int, data: ByteArray, length: Int): Int? {
        if (length < 12) return null
        val got = (data[0].toInt() and 0xFF shl 8) or (data[1].toInt() and 0xFF)
        if (got != id || data[2].toInt() and 0x80 == 0) return null
        return data[3].toInt() and 0x0F
    }

    /** NOERROR وNXDOMAIN يعنيان أن المحلّل أجاب. */
    fun answered(rcode: Int) = rcode == 0 || rcode == 3
}

object SpeedMath {
    fun mbps(bytes: Long, millis: Long): Double = if (millis <= 0) 0.0 else bytes * 8.0 / millis / 1000.0

    /** المزود الذي ظهرت على عدّاده 80% على الأقل من البايتات المنزّلة، وحده؛ وإلا null. */
    fun carrier(before: Map<String, Long>, after: Map<String, Long>, downloaded: Long): String? {
        if (downloaded <= 0) return null
        return after.filter { (wan, v) -> before[wan]?.let { v - it >= downloaded * 8 / 10 } == true }.keys.singleOrNull()
    }
}
