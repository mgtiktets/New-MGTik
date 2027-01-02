package ps.mgtik.hotspot.domain

import org.junit.Assert.assertEquals
import org.junit.Test
import ps.mgtik.hotspot.domain.routerbackup.RouterBackupRules
import java.util.Locale

/** أسماء الملفات يجب أن تبقى بأرقام لاتينية مهما كانت لغة التطبيق. */
class LocaleDigitsTest {
    @Test fun generatedNamesKeepLatinDigitsUnderArabicLocale() {
        val old = Locale.getDefault()
        try {
            Locale.setDefault(Locale("ar"))
            assertEquals("mgtik-10-0-0-1-20270102-030405",
                RouterBackupRules.autoName("mgtik", "10.0.0.1", 2027, 1, 2, 3, 4, 5))
        } finally {
            Locale.setDefault(old)
        }
    }
}
