package ps.mgtik.hotspot.domain.usecase

import ps.mgtik.hotspot.domain.model.CategoryStatus
import ps.mgtik.hotspot.domain.model.ProfileClassification

/**
 * قواعد تصنيف الباقات (نقية): التصنيف وسم إداري (اسم/وصف/حالة) لا يحمل إعدادات تشغيلية ولا أسعاراً.
 * الإعدادات التشغيلية مصدرها الوحيد الباقة وLimitation على الراوتر؛ والسعر مصدره الفئة وقواعد التسعير.
 */
object ClassificationRules {
    const val ERR_NAME_REQUIRED = "ERR_CLASSIFICATION_NAME_REQUIRED"
    const val ERR_NAME_EXISTS = "ERR_CLASSIFICATION_NAME_EXISTS"
    const val ERR_INACTIVE = "ERR_CLASSIFICATION_INACTIVE"

    /** حقل ← رمز الخطأ. فارغ = صالح. الحقل الوحيد المُتحقَّق منه: name. */
    fun validate(c: ProfileClassification): Map<String, String> = buildMap {
        if (c.nameAr.isBlank()) put("name", ERR_NAME_REQUIRED)
    }

    /** الاسم فريد بين التصنيفات (قص + دمج المسافات + حالة أحرف)، ويشمل المؤرشفة. */
    fun nameClash(candidate: ProfileClassification, all: List<ProfileClassification>): Boolean {
        val n = PricingPolicy.normalizeName(candidate.nameAr)
        return n.isNotEmpty() && all.any { it.key != candidate.key && PricingPolicy.normalizeName(it.nameAr) == n }
    }

    /** ربط جديد (إنشاء/تعديل بروفايل) لا يقبل إلا تصنيفاً موجوداً ونشطاً. null = مسموح. */
    fun checkAssignable(classification: ProfileClassification?): String? = when {
        classification == null -> ERR_INACTIVE
        classification.status != CategoryStatus.ACTIVE -> ERR_INACTIVE
        else -> null
    }
}
