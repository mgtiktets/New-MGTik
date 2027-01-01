package ps.mgtik.hotspot.domain.usecase

import ps.mgtik.hotspot.domain.model.OperationalSetting
import ps.mgtik.hotspot.domain.model.Profile
import ps.mgtik.hotspot.domain.model.ProfileCategory

/**
 * ProfileDetailRules - قواعد نقية (بلا Android) لتعديل البروفايل من صفحة التفاصيل، مقسومة إلى ثلاثة تعديلات مستقلة:
 * إدارية، تشغيلية، تجارية. تبني الحقول التي تُرسَل إلى `updateCloudProfile` (أو الفئة) بعد التحقق، ولا تكتب شيئاً بنفسها.
 *
 * مبدأ: لا يُخمَّن شيء. الحقل الفارغ يعني «غير محدد». الباقة (مع Limitation على الراوتر) هي المصدر الوحيد للإعدادات التشغيلية؛
 * التصنيف وسم إداري فقط ولا يؤثر في أي قيمة.
 */
object ProfileDetailRules {

    // ---- رموز أخطاء الحقول (تُترجَم في الواجهة)
    const val ERR_NAME_REQUIRED = "ERR_PROFILE_NAME_REQUIRED"
    const val ERR_SPEED_INVALID = "ERR_PROFILE_SPEED_INVALID"
    const val ERR_SHARED_USERS_INVALID = "ERR_PROFILE_SHARED_USERS_INVALID"
    const val ERR_UPTIME_INVALID = "ERR_PROFILE_UPTIME_INVALID"
    const val ERR_TRANSFER_INVALID = "ERR_PROFILE_TRANSFER_INVALID"
    const val ERR_PRICE_INVALID = "ERR_PROFILE_PRICE_INVALID"
    const val ERR_VALIDITY_INVALID = "ERR_PROFILE_VALIDITY_INVALID"

    /** مفاتيح حقول الأخطاء. */
    object Field {
        const val NAME = "name"
        const val SPEED = "speed"
        const val SHARED_USERS = "sharedUsers"
        const val UPTIME = "uptime"
        const val TRANSFER = "transfer"
        const val VALIDITY = "validity"
        const val RETAIL = "retail"
        const val WHOLESALE = "wholesale"
    }

    // =====================================================================================================
    // 1) إداري
    // =====================================================================================================

    data class AdminInput(
        val nameAr: String,
        val nameEn: String,
        val description: String,
        val categoryId: String?,
        val classificationKey: String?
    )

    sealed interface AdminPlan {
        data class Ok(val fields: Map<String, Any?>) : AdminPlan {
            val isEmpty: Boolean get() = fields.isEmpty()
        }
        data class Invalid(val errors: Map<String, String>) : AdminPlan
    }

    fun planAdmin(profile: Profile, input: AdminInput): AdminPlan {
        val nameAr = input.nameAr.trim().replace(Regex("\\s+"), " ")
        if (nameAr.isBlank()) return AdminPlan.Invalid(mapOf(Field.NAME to ERR_NAME_REQUIRED))
        val fields = linkedMapOf<String, Any?>()
        if (nameAr != profile.displayNameAr) fields["display_name_ar"] = nameAr
        val nameEn = input.nameEn.trim()
        // الاسم الإنجليزي الفارغ لا يمسح الموجود (الحقل غير قابل للإفراغ في المستودع)
        if (nameEn.isNotEmpty() && nameEn != profile.displayNameEn) fields["display_name_en"] = nameEn
        val description = input.description.trim().ifEmpty { null }
        if (description != profile.description?.trim()?.ifEmpty { null }) fields["description"] = description
        if (input.categoryId != profile.categoryId) fields["category_id"] = input.categoryId
        if (input.classificationKey != profile.classificationKey) fields["classification_key"] = input.classificationKey
        return AdminPlan.Ok(fields)
    }

    // =====================================================================================================
    // 2) تشغيلي
    // =====================================================================================================

    /**
     * مدخلات التعديل التشغيلي (كلها قيم الباقة نفسها؛ لا وراثة).
     * السرعة: نص اتجاه واحد (مثل 5M أو 512k)؛ فارغ = بلا حد. المدة/الحجم: فارغ = غير محدد (لا تُخترع قيمة).
     */
    data class OperationalInput(
        val downloadText: String,
        val uploadText: String,
        val sharedUsersText: String,
        /** null = القيمة الحالية لا تُمثَّل بوحدات التعديل فتبقى كما هي (لا تُمسح بصمت). */
        val uptimeText: String?,
        val uptimeUnit: UptimeUnit,
        /** null = كما سبق (حجم لا يمثّله عدد صحيح من MB). */
        val transferText: String?,
        val transferUnit: TransferUnit,
        /** عدد أجهزة غير محدود (قرار صريح للباقة). null = لا يُلمس. true يغلب [sharedUsersText] ويجعل الإعداد خاصاً بالباقة. */
        val sharedUnlimited: Boolean? = null,
        /** صلاحية غير محدودة. null = لا تُلمس. true تغلب [validityText] وتصفّر الساعات المخزَّنة (كما عند الإنشاء). */
        val validityUnlimited: Boolean? = null,
        /** مدة الصلاحية بعدد صحيح موجب؛ فارغ = غير محددة؛ null = لا تُلمس. */
        val validityText: String? = null,
        /** ساعات الوحدة المختارة: 1 ساعة، 24 يوم، 720 شهر. */
        val validityUnitHours: Int = 24,
        /** true = تبدأ الصلاحية عند الإسناد، false = عند أول مصادقة؛ null = لا تُلمس. */
        val startAssigned: Boolean? = null
    )

    /**
     * خطة تعديل تشغيلي جاهزة للتأكيد والتنفيذ.
     * @property changed الإعدادات التي تتغير قيمتها.
     * @property touchesRouterProfile تغيّر السرعة/عدد الجلسات: يُدفَع إلى الباقة على الراوتر فيسري فوراً على كل مستخدميه.
     * @property touchesUserLimits تغيّر المدة/الحجم: تُسجَّل في الباقة وتُطبَّق على الحسابات **الجديدة** فقط؛ الحسابات القائمة لا تُمسّ.
     */
    data class OperationalPlan(
        val profileId: String,
        val fields: Map<String, Any?>,
        val changed: Set<OperationalSetting>,
        val touchesRouterProfile: Boolean,
        val touchesUserLimits: Boolean,
        /** تغيّرت الصلاحية أو سياسة بدايتها (تُدفع إلى بروفايل User Manager وتسري على من يُسنَد إليها لاحقاً). */
        val validityChanged: Boolean = false
    ) {
        val isEmpty: Boolean get() = fields.isEmpty()
    }

    sealed interface OperationalOutcome {
        data class Ok(val plan: OperationalPlan) : OperationalOutcome
        data class Invalid(val errors: Map<String, String>) : OperationalOutcome
    }

    /** سرعة اتجاه واحد (kbps): فارغ = 0 (بلا حد)، صيغة فيها «/» أو غير صالحة = null. */
    private fun parseOneWay(text: String): Int? {
        val t = text.trim()
        if (t.isEmpty()) return 0
        if (t.contains('/')) return null
        val r = ProfileInputValidator.parseRateLimit(t) ?: return null
        return r.rxKbps
    }

    fun planOperational(profile: Profile, input: OperationalInput): OperationalOutcome {
        val errors = linkedMapOf<String, String>()
        val sharedUnlimited = input.sharedUnlimited ?: profile.sharedUnlimited
        val sharedUnlimitedChanged = sharedUnlimited != profile.sharedUnlimited

        var tx = profile.rateLimitTxKbps
        var rx = profile.rateLimitRxKbps
        run {
            val d = parseOneWay(input.downloadText)
            val u = parseOneWay(input.uploadText)
            if (d == null || u == null) errors[Field.SPEED] = ERR_SPEED_INVALID else { tx = d; rx = u }
        }
        var shared = profile.sharedUsers
        if (!sharedUnlimited) {
            val n = input.sharedUsersText.trim().toIntOrNull()
            if (n == null || n !in 1..ProfileFieldRules.MAX_SHARED_USERS) errors[Field.SHARED_USERS] = ERR_SHARED_USERS_INVALID else shared = n
        }
        var uptime = profile.limitUptimeSeconds
        if (input.uptimeText != null) when (val p = UsageLimits.parseUptime(input.uptimeText, input.uptimeUnit)) {
            UsageLimits.Parsed.Unspecified -> uptime = null
            is UsageLimits.Parsed.Value -> uptime = p.amount
            UsageLimits.Parsed.Invalid -> errors[Field.UPTIME] = ERR_UPTIME_INVALID
        }
        var transfer = profile.limitTransferBytes
        if (input.transferText != null) when (val p = UsageLimits.parseTransfer(input.transferText, input.transferUnit)) {
            UsageLimits.Parsed.Unspecified -> transfer = null
            is UsageLimits.Parsed.Value -> transfer = p.amount
            UsageLimits.Parsed.Invalid -> errors[Field.TRANSFER] = ERR_TRANSFER_INVALID
        }

        // الصلاحية وسياسة بدايتها: لا تُلمس ما لم تُرسَل. غير المحدودة تصفّر الساعات كما عند الإنشاء (لا قيمة مخفية تتعارض مع «غير محدودة»).
        val validityUnlimited = input.validityUnlimited ?: profile.validityUnlimited
        var validityHours = profile.validityHours
        if (input.validityUnlimited != null || input.validityText != null) {
            if (validityUnlimited) validityHours = 0
            else if (input.validityText != null) {
                val t = input.validityText.trim()
                if (t.isEmpty()) validityHours = 0
                else {
                    val n = t.toLongOrNull()?.takeIf { it in 1..Int.MAX_VALUE }
                    val h = n?.let { it * input.validityUnitHours.coerceAtLeast(1) }
                    if (h == null || h > Int.MAX_VALUE) errors[Field.VALIDITY] = ERR_VALIDITY_INVALID else validityHours = h.toInt()
                }
            }
        }
        val validityStart = input.startAssigned?.let { if (it) "assigned" else "first_auth" } ?: profile.validityStart
        if (errors.isNotEmpty()) return OperationalOutcome.Invalid(errors)

        val fields = linkedMapOf<String, Any?>()
        if (tx != profile.rateLimitTxKbps || rx != profile.rateLimitRxKbps) {
            fields["rate_limit_tx_kbps"] = tx
            fields["rate_limit_rx_kbps"] = rx
        }
        if (shared != profile.sharedUsers) fields["shared_users"] = shared
        if (uptime != profile.limitUptimeSeconds) fields["limit_uptime_seconds"] = uptime
        if (transfer != profile.limitTransferBytes) fields["limit_transfer_bytes"] = transfer
        if (sharedUnlimitedChanged) fields["shared_unlimited"] = sharedUnlimited
        if (validityHours != profile.validityHours) fields["validity_hours"] = validityHours
        if (validityUnlimited != profile.validityUnlimited) fields["validity_unlimited"] = validityUnlimited
        if (validityStart != profile.validityStart) fields["validity_start"] = validityStart
        val validityChanged = validityHours != profile.validityHours || validityUnlimited != profile.validityUnlimited ||
            validityStart != profile.validityStart

        // الأثر: مقارنة المخزَّن بالجديد (الحجم يُقارَن بقيمته الفعلية ownTransferBytes بما فيها الحصة القديمة)
        val after = profile.copy(
            rateLimitTxKbps = tx, rateLimitRxKbps = rx, sharedUsers = shared,
            limitUptimeSeconds = uptime, limitTransferBytes = transfer
        )
        val changed = buildSet {
            if (rx != profile.rateLimitRxKbps || tx != profile.rateLimitTxKbps) add(OperationalSetting.SPEED)
            if (shared != profile.sharedUsers || sharedUnlimitedChanged) add(OperationalSetting.SHARED_USERS)
            if (uptime != profile.limitUptimeSeconds) add(OperationalSetting.LIMIT_UPTIME)
            if (after.ownTransferBytes != profile.ownTransferBytes) add(OperationalSetting.LIMIT_TRANSFER)
        }
        return OperationalOutcome.Ok(
            OperationalPlan(
                profileId = profile.id,
                fields = fields,
                changed = changed,
                // في User Manager كل الإعدادات التشغيلية الأربعة (سرعة/جلسات/وقت/نقل) تعيش في Limitation/Profile على الراوتر.
                touchesRouterProfile = changed.isNotEmpty() || validityChanged,
                touchesUserLimits = OperationalSetting.LIMIT_UPTIME in changed || OperationalSetting.LIMIT_TRANSFER in changed,
                validityChanged = validityChanged
            )
        )
    }

    // =====================================================================================================
    // 3) تجاري
    // =====================================================================================================

    data class CommercialInput(val retailText: String, val wholesaleText: String)

    sealed interface CommercialOutcome {
        /** [category] الفئة بعد التعديل (السعر يُحفظ عليها وحدها)؛ [noChange] لا تغيير. */
        data class Ok(val category: ProfileCategory, val noChange: Boolean) : CommercialOutcome
        data class Invalid(val errors: Map<String, String>) : CommercialOutcome
    }

    private fun parsePrice(text: String): Long? { // -1 = غير صالح
        val t = text.trim()
        if (t.isEmpty()) return null
        val v = ProfileInputValidator.parsePriceMinor(t) ?: return -1L
        return if (PricingPolicy.isPriceValid(v)) v else -1L
    }

    /**
     * السعر مصدره الفئة وحدها (يسري على كل باقاتها للعمليات الجديدة). باقة بلا فئة لا سعر لها: التعديل مرفوض.
     * الحقل الفارغ = غير محدد لذلك السياق.
     */
    fun planCommercial(category: ProfileCategory?, input: CommercialInput): CommercialOutcome {
        if (category == null) return CommercialOutcome.Invalid(mapOf(Field.RETAIL to ERR_PRICE_INVALID))
        val errors = linkedMapOf<String, String>()
        val retail = parsePrice(input.retailText)
        val wholesale = parsePrice(input.wholesaleText)
        if (retail == -1L) errors[Field.RETAIL] = ERR_PRICE_INVALID
        if (wholesale == -1L) errors[Field.WHOLESALE] = ERR_PRICE_INVALID
        if (errors.isNotEmpty()) return CommercialOutcome.Invalid(errors)
        val updated = category.copy(retailPriceMinor = retail, wholesalePriceMinor = wholesale)
        return CommercialOutcome.Ok(
            updated,
            noChange = updated.retailPriceMinor == category.retailPriceMinor && updated.wholesalePriceMinor == category.wholesalePriceMinor
        )
    }
}
