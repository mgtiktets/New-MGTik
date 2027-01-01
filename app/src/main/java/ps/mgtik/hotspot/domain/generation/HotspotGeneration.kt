package ps.mgtik.hotspot.domain.generation

import ps.mgtik.hotspot.domain.export.VoucherTxtFormatter

/**
 * HotspotGeneration - توليد مبسّط لمستخدمي Hotspot (إعداد بيانات للمعاينة والتصدير فقط؛ لا يكتب على الراوتر).
 * يعيد استعمال [VoucherCodeGenerator] وحدود [GenerationRules] وصيغة [VoucherTxtFormatter] دون نسخ منطقها.
 */
object HotspotGeneration {

    /** نوع أسماء المستخدمين: أرقام تسلسلية من نقطة البداية، أو حروف/حروف وأرقام عشوائية بعد البادئة. */
    enum class UserType { NUMERIC, LETTERS, ALPHANUMERIC }

    sealed class Result {
        data class Ok(val credentials: List<GeneratedCredential>) : Result()
        /** [code] رمز معياري من [GenerationRules] يُترجم في الواجهة بـ ErrorTranslator. */
        data class Error(val code: String) : Result()
    }

    private val TRAILING_NUMBER = Regex("^(.*?)(\\d+)$")
    private const val RANDOM_CODE_LENGTH = 6
    private const val DEFAULT_SEQUENCE_WIDTH = 4

    /**
     * @param start بداية التسلسل: «user1001» ⇒ بادئة user والعدّ من 1001 بعرض 4. في النوعين العشوائيين تُعدّ بادئة.
     * @param taken أسماء موجودة على الراوتر تُتخطّى كي لا تتكرر.
     */
    fun generate(
        start: String,
        count: Int,
        userType: UserType,
        passwordType: PasswordType,
        passwordLength: Int,
        comment: String,
        taken: Set<String>
    ): Result {
        val seed = start.trim()
        if (count <= 0) return Result.Error(GenerationRules.ERR_COUNT_INVALID)
        if (count > GenerationRules.MAX_COUNT) return Result.Error(GenerationRules.ERR_COUNT_LIMIT_EXCEEDED)
        if (comment.length > GenerationRules.MAX_COMMENT_LENGTH) return Result.Error(GenerationRules.ERR_COMMENT_INVALID)
        if (passwordType != PasswordType.SAME_AS_USERNAME && passwordLength !in GenerationRules.MIN_PASSWORD_LENGTH..GenerationRules.MAX_PASSWORD_LENGTH) {
            return Result.Error(GenerationRules.ERR_PASSWORD_LENGTH_INVALID)
        }
        val pwLen = if (passwordType == PasswordType.SAME_AS_USERNAME) 0 else passwordLength

        return try {
            when (userType) {
                UserType.NUMERIC -> {
                    val m = TRAILING_NUMBER.matchEntire(seed)
                    val prefix = m?.groupValues?.get(1) ?: seed
                    val digits = m?.groupValues?.get(2)
                    val number = digits?.toLongOrNull() ?: if (digits == null) 1L else return Result.Error(GenerationRules.ERR_LENGTH_INVALID)
                    val width = digits?.length ?: DEFAULT_SEQUENCE_WIDTH
                    if (number < 1 || width > GenerationRules.MAX_CODE_LENGTH) return Result.Error(GenerationRules.ERR_LENGTH_INVALID)
                    if (!prefixOk(prefix)) return Result.Error(GenerationRules.ERR_PREFIX_INVALID)
                    val batch = VoucherCodeGenerator.generateSequential(
                        count = count, startNumber = number, maxNumbers = count + taken.size, prefix = prefix,
                        codeLength = width, taken = taken, passwordType = passwordType, passwordLength = pwLen
                    )
                    if (batch.credentials.size < count) Result.Error(GenerationRules.ERR_KEYSPACE_TOO_SMALL) else Result.Ok(batch.credentials)
                }
                UserType.LETTERS, UserType.ALPHANUMERIC -> {
                    if (!prefixOk(seed)) return Result.Error(GenerationRules.ERR_PREFIX_INVALID)
                    val format = if (userType == UserType.LETTERS) CodeFormat.UPPERCASE_ONLY else CodeFormat.ALPHANUMERIC
                    if (VoucherCodeGenerator.keyspace(format, RANDOM_CODE_LENGTH) < count * 2.0) return Result.Error(GenerationRules.ERR_KEYSPACE_TOO_SMALL)
                    Result.Ok(
                        VoucherCodeGenerator.generate(
                            count = count, format = format, prefix = seed, codeLength = RANDOM_CODE_LENGTH,
                            taken = taken, passwordType = passwordType, passwordLength = pwLen
                        )
                    )
                }
            }
        } catch (e: IllegalStateException) {
            Result.Error(GenerationRules.ERR_KEYSPACE_TOO_SMALL)
        }
    }

    private fun prefixOk(prefix: String) =
        prefix.length <= GenerationRules.MAX_PREFIX_LENGTH + GenerationRules.MAX_CODE_LENGTH && Regex("^[A-Za-z0-9_-]*$").matches(prefix)

    /** نص TXT الثابت نفسه المستعمل في تصدير الدفعات (رأسية، عنوانا العمودين، ثم سطر لكل مستخدم). */
    fun toTxt(profile: String, comment: String, rows: List<GeneratedCredential>): String {
        val header = buildString {
            append("Hotspot users - profile: ").append(profile)
            if (comment.isNotBlank()) append(" - comment: ").append(comment)
            append(" - count: ").append(rows.size)
        }
        return VoucherTxtFormatter.format(header, "username\tpassword", rows.map { VoucherTxtFormatter.Row(it.username, it.password) })
    }

    /** نص للنسخ: «username<TAB>password» لكل سطر بلا رأسية. */
    fun toClipboardText(rows: List<GeneratedCredential>): String =
        rows.joinToString("\n") { "${it.username}\t${it.password}" }
}
