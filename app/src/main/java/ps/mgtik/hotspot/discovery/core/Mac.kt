package ps.mgtik.hotspot.discovery.core

/** تصنيف عنوان MAC قبل أي مطابقة OUI (IEEE 802: بتّا I/G وU/L في البايت الأول). */
enum class MacClass {
    /** عنوان عام أحادي الإرسال: يحمل OUI مخصَّصاً من IEEE ويصلح للبحث عن الشركة. */
    UNICAST_GLOBAL,
    /** بتّ U/L = 1: عنوان محلي (غالباً عشوائي/افتراضي)؛ لا OUI حقيقي فيه ولا يُبحث عنه. */
    UNICAST_LOCAL,
    /** بتّ I/G = 1: جماعي/بث؛ ليس عنوان جهاز. */
    MULTICAST,
    /** صيغة غير صالحة أو صفري. */
    INVALID
}

object Mac {
    private val HEX = Regex("^[0-9A-Fa-f]{12}$")

    /** يقبل `AA:BB:..` و`AA-BB-..` و`AABB.CCDD.EEFF` و`AABBCCDDEEFF`؛ يعيد `AA:BB:CC:DD:EE:FF` أو null. */
    fun normalize(raw: String?): String? {
        val hex = raw?.trim()?.replace(":", "")?.replace("-", "")?.replace(".", "") ?: return null
        if (!HEX.matches(hex)) return null
        return hex.uppercase().chunked(2).joinToString(":")
    }

    /** الأرقام السداسية العشرية الاثنا عشر بلا فواصل (للمطابقة)، أو null. */
    fun hex(raw: String?): String? = normalize(raw)?.replace(":", "")

    fun classify(raw: String?): MacClass {
        val hex = hex(raw) ?: return MacClass.INVALID
        if (hex == "000000000000" || hex == "FFFFFFFFFFFF") return MacClass.INVALID
        val first = hex.substring(0, 2).toInt(16)
        return when {
            first and 0x01 != 0 -> MacClass.MULTICAST
            first and 0x02 != 0 -> MacClass.UNICAST_LOCAL
            else -> MacClass.UNICAST_GLOBAL
        }
    }

    /** يصلح العنوان مفتاح هوية ثابتاً للجهاز؟ (محلي/عشوائي يصلح مفتاحاً للجلسة لكنه غير مستقر عبر الاتصالات.) */
    fun isUsableKey(raw: String?): Boolean = classify(raw).let { it == MacClass.UNICAST_GLOBAL || it == MacClass.UNICAST_LOCAL }
}
