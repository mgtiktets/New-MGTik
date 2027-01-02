package ps.mgtik.hotspot.domain.generation

import java.util.Random

/**
 * مخطِّط توليد مستخدمي Hotspot (نقي، بلا كتابة على الراوتر): يحوّل خيارات الشاشة إلى قائمة مستخدمين دقيقة هي نفسها التي ستُنشأ،
 * مع التحقق من المدخلات ومعاينة النطاق وتخطّي الأسماء الموجودة. يعيد استعمال [VoucherCodeGenerator] وحدود [GenerationRules].
 * خصائص مستخدم Hotspot فقط (name/password/profile/comment/server/limit-uptime/limit-bytes-total)، ولا شيء من User Manager.
 */
object HotspotGenerationPlanner {

    enum class PasswordMode { RANDOM, FIXED, SAME_AS_USERNAME }

    data class Options(
        val count: Int = 10,
        val userType: HotspotGeneration.UserType = HotspotGeneration.UserType.NUMERIC,
        val prefix: String = "user",
        val startSerial: Long = 1,
        /** عدد خانات الرقم التسلسلي (يُصفَّر يساراً). */
        val digits: Int = 4,
        /** «عشوائي»: مع النمط الرقمي تُولَّد أرقام عشوائية بطول [digits] بدل التسلسل (نقطة البداية تُهمل). */
        val randomNumbers: Boolean = false,
        /** طول الجزء العشوائي من الاسم (بعد البادئة) في نمطي الحروف/الحروف والأرقام. */
        val randomLength: Int = 6,
        val passwordMode: PasswordMode = PasswordMode.RANDOM,
        val passwordType: PasswordType = PasswordType.NUMERIC_ONLY,
        val passwordLength: Int = 6,
        val fixedPassword: String = "",
        val profile: String = "",
        /** اسم Hotspot server؛ فارغ = لا يُرسل (الافتراضي all في RouterOS). */
        val server: String = "",
        val comment: String = "",
        /** حد مدة على مستوى المستخدم (limit-uptime) بصيغة RouterOS مثل 1d أو 2h30m؛ فارغ = لا يُرسل. */
        val limitUptime: String = "",
        /** حد نقل على مستوى المستخدم (limit-bytes-total): بايتات أو رقم مع K/M/G؛ فارغ = لا يُرسل. */
        val limitBytesTotal: String = ""
    )

    enum class Field { COUNT, PREFIX, START, DIGITS, RANDOM_LENGTH, PASSWORD_LENGTH, FIXED_PASSWORD, PROFILE, COMMENT, LIMIT_UPTIME, LIMIT_BYTES, SPACE }

    data class Plan(
        val credentials: List<GeneratedCredential>,
        val errors: Map<Field, String>,
        /** أسماء من التسلسل كانت موجودة على الراوتر فتُخطّيت (لا استبدال ولا تكرار). */
        val skippedExisting: Int,
        val firstUsername: String?,
        val lastUsername: String?,
        /** limit-bytes-total بالبايتات بعد التحويل؛ null = لا حد. */
        val limitBytes: Long?
    ) {
        val valid: Boolean get() = errors.isEmpty() && credentials.isNotEmpty()
    }

    private val PREFIX_RE = Regex("^[A-Za-z0-9_-]*$")
    private val UPTIME_RE = Regex("^(\\d+[wdhms])+$|^\\d{1,3}:\\d{2}:\\d{2}$")
    private val BYTES_RE = Regex("^(\\d+)([kKmMgG]?)$")
    const val MAX_FIXED_PASSWORD = 64

    /** يحوّل «500M» إلى بايتات (K=1024). null إن لم تصلح الصيغة أو كانت صفراً. */
    fun parseBytes(text: String): Long? {
        val m = BYTES_RE.matchEntire(text.trim()) ?: return null
        val n = m.groupValues[1].toLongOrNull() ?: return null
        val mult = when (m.groupValues[2].lowercase()) { "k" -> 1L shl 10; "m" -> 1L shl 20; "g" -> 1L shl 30; else -> 1L }
        if (n <= 0 || n > Long.MAX_VALUE / mult) return null
        return n * mult
    }

    fun plan(o: Options, taken: Set<String>, random: Random = java.security.SecureRandom()): Plan {
        val errors = LinkedHashMap<Field, String>()
        fun bad(f: Field, code: String) { errors.putIfAbsent(f, code) }

        if (o.count <= 0) bad(Field.COUNT, GenerationRules.ERR_COUNT_INVALID)
        else if (o.count > GenerationRules.MAX_COUNT) bad(Field.COUNT, GenerationRules.ERR_COUNT_LIMIT_EXCEEDED)
        if (o.profile.isBlank()) bad(Field.PROFILE, GenerationRules.ERR_PROFILE_REQUIRED)
        if (o.prefix.length > GenerationRules.MAX_PREFIX_LENGTH || !PREFIX_RE.matches(o.prefix)) bad(Field.PREFIX, GenerationRules.ERR_PREFIX_INVALID)
        if (o.comment.length > GenerationRules.MAX_COMMENT_LENGTH) bad(Field.COMMENT, GenerationRules.ERR_COMMENT_INVALID)

        val numeric = o.userType == HotspotGeneration.UserType.NUMERIC
        val sequential = numeric && !o.randomNumbers
        if (numeric) {
            if (o.digits !in 1..GenerationRules.MAX_CODE_LENGTH) bad(Field.DIGITS, GenerationRules.ERR_LENGTH_INVALID)
            else if (sequential && (o.startSerial < 1 || o.startSerial.toString().length > o.digits)) bad(Field.START, GenerationRules.ERR_LENGTH_INVALID)
        } else if (o.randomLength !in GenerationRules.MIN_CODE_LENGTH..GenerationRules.MAX_CODE_LENGTH) bad(Field.RANDOM_LENGTH, GenerationRules.ERR_LENGTH_INVALID)

        when (o.passwordMode) {
            PasswordMode.RANDOM -> if (o.passwordLength !in GenerationRules.MIN_PASSWORD_LENGTH..GenerationRules.MAX_PASSWORD_LENGTH) bad(Field.PASSWORD_LENGTH, GenerationRules.ERR_PASSWORD_LENGTH_INVALID)
            PasswordMode.FIXED -> if (o.fixedPassword.isBlank() || o.fixedPassword.length > MAX_FIXED_PASSWORD || o.fixedPassword.any { it.isWhitespace() }) bad(Field.FIXED_PASSWORD, GenerationRules.ERR_PASSWORD_LENGTH_INVALID)
            PasswordMode.SAME_AS_USERNAME -> Unit
        }
        if (o.limitUptime.isNotBlank() && !UPTIME_RE.matches(o.limitUptime.trim())) bad(Field.LIMIT_UPTIME, GenerationRules.ERR_FORMAT_INVALID)
        val limitBytes = if (o.limitBytesTotal.isBlank()) null else parseBytes(o.limitBytesTotal)
        if (o.limitBytesTotal.isNotBlank() && limitBytes == null) bad(Field.LIMIT_BYTES, GenerationRules.ERR_FORMAT_INVALID)

        if (errors.isNotEmpty()) return Plan(emptyList(), errors, 0, null, null, limitBytes)

        // كلمة المرور الثابتة والمطابقة تمرّان بـ SAME_AS_USERNAME ثم تُستبدل الثابتة؛ العشوائية بنوعها وطولها
        val pType = if (o.passwordMode == PasswordMode.RANDOM) o.passwordType else PasswordType.SAME_AS_USERNAME
        val pLen = if (o.passwordMode == PasswordMode.RANDOM && pType != PasswordType.SAME_AS_USERNAME) o.passwordLength else 0
        val rows: List<GeneratedCredential>
        var skipped = 0
        try {
            if (sequential) {
                val batch = VoucherCodeGenerator.generateSequential(
                    count = o.count, startNumber = o.startSerial, maxNumbers = o.count + taken.size,
                    prefix = o.prefix, codeLength = o.digits, taken = taken, random = random, passwordType = pType, passwordLength = pLen
                )
                skipped = batch.skipped
                rows = batch.credentials
            } else {
                val format = when (o.userType) {
                    HotspotGeneration.UserType.NUMERIC -> CodeFormat.NUMERIC_ONLY
                    HotspotGeneration.UserType.LETTERS -> CodeFormat.UPPERCASE_ONLY
                    HotspotGeneration.UserType.ALPHANUMERIC -> CodeFormat.ALPHANUMERIC
                }
                val len = if (numeric) o.digits else o.randomLength
                if (VoucherCodeGenerator.keyspace(format, len) < o.count * 2.0) { bad(Field.SPACE, GenerationRules.ERR_KEYSPACE_TOO_SMALL); return Plan(emptyList(), errors, 0, null, null, limitBytes) }
                rows = VoucherCodeGenerator.generate(
                    count = o.count, format = format, prefix = o.prefix, codeLength = len,
                    taken = taken, random = random, passwordType = pType, passwordLength = pLen
                )
            }
        } catch (e: IllegalStateException) {
            bad(Field.SPACE, GenerationRules.ERR_KEYSPACE_TOO_SMALL)
            return Plan(emptyList(), errors, 0, null, null, limitBytes)
        }
        if (rows.size < o.count) { bad(Field.SPACE, GenerationRules.ERR_KEYSPACE_TOO_SMALL); return Plan(emptyList(), errors, skipped, null, null, limitBytes) }
        val final = if (o.passwordMode == PasswordMode.FIXED) rows.map { it.copy(password = o.fixedPassword) } else rows
        return Plan(final, errors, skipped, final.firstOrNull()?.username, final.lastOrNull()?.username, limitBytes)
    }
}
