package ps.mgtik.hotspot.ui.util

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import ps.mgtik.hotspot.R
import java.util.Locale

/** عرض قيود الاستخدام للمستخدم: null = «غير محدد» (لا يُعرض صفر). المدة بالثواني والحجم بالبايت (ثنائي 1024). */
@Composable
fun formatLimitDuration(seconds: Long?): String = formatLimitDuration(LocalContext.current, seconds)

@Composable
fun formatLimitBytes(bytes: Long?): String = formatLimitBytes(LocalContext.current, bytes)

/** نسخة بلا Compose للاستعمال خارج الواجهة (ViewModel/نص مرسل): نفس التنسيق والنصوص تماماً. */
fun formatLimitDuration(context: Context, seconds: Long?): String {
    if (seconds == null) return context.getString(R.string.limit_unlimited)
    val days = seconds / 86_400
    val hours = seconds % 86_400 / 3_600
    val minutes = seconds % 3_600 / 60
    return when {
        days > 0 -> context.getString(R.string.limit_duration_days_hours_fmt, days, hours)
        hours > 0 -> context.getString(R.string.limit_duration_hours_minutes_fmt, hours, minutes)
        minutes > 0 -> context.getString(R.string.limit_duration_minutes_fmt, minutes)
        else -> context.getString(R.string.limit_duration_seconds_fmt, seconds)
    }
}

fun formatLimitBytes(context: Context, bytes: Long?): String {
    if (bytes == null) return context.getString(R.string.limit_unlimited)
    fun trimmed(value: Double) = String.format(Locale.US, "%.2f", value).trimEnd('0').trimEnd('.')
    return when {
        bytes >= 1_073_741_824L -> context.getString(R.string.limit_bytes_gb_fmt, trimmed(bytes / 1_073_741_824.0))
        bytes >= 1_048_576L -> context.getString(R.string.limit_bytes_mb_fmt, trimmed(bytes / 1_048_576.0))
        bytes >= 1_024L -> context.getString(R.string.limit_bytes_kb_fmt, trimmed(bytes / 1_024.0))
        else -> context.getString(R.string.limit_bytes_b_fmt, bytes)
    }
}

/**
 * «المدة المتبقية» لنص المشاركة: من تاريخ الانتهاء المحسوب (لا تخمين). null = غير معروفة فيُحذف سطرها
 * (لم تبدأ الصلاحية بعد، أو لا ملف باقة مقروء). منتهية ⇒ «انتهت الصلاحية»، وملف بلا صلاحية ⇒ «غير محدودة».
 */
@Composable
fun shareRemainingText(expiresAt: java.time.Instant?, unlimited: Boolean, now: java.time.Instant): String? {
    if (expiresAt != null) {
        val left = java.time.Duration.between(now, expiresAt).seconds
        return if (left <= 0L) stringResource(R.string.ua_validity_expired) else formatLimitDuration(left)
    }
    return if (unlimited) stringResource(R.string.profile_validity_unlimited) else null
}
