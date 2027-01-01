package ps.mgtik.hotspot.data.cloud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import ps.mgtik.hotspot.core.result.ApiError
import ps.mgtik.hotspot.data.cloud.source.CloudSettingsDataSource

/** فشل الحفظ السحابي يحمل رمز مرحلته (لا ERR_TIMEOUT العام) فيتميّز عن مهلة الراوتر. */
class CloudSaveErrorCodesTest {

    private val cloudCodes = listOf(
        CloudSettingsDataSource.ERR_CLOUD_SAVE_PREFLIGHT,
        CloudSettingsDataSource.ERR_CLOUD_SAVE_WRITE_TIMEOUT,
        CloudSettingsDataSource.ERR_CLOUD_SAVE_VERIFY_TIMEOUT,
        CloudSettingsDataSource.ERR_CLOUD_SAVE_DENIED
    )

    @Test
    fun stage_exceptions_map_to_their_own_code_not_generic_timeout() {
        cloudCodes.forEach { code ->
            assertEquals(code, ApiError.mapThrowable(IllegalStateException(code)).code)
            // السبب الأصلي مرفق: الرمز يُستخرج رغم التغليف
            assertEquals(code, ApiError.mapThrowable(IllegalStateException(code, RuntimeException("root"))).code)
            assertNotEquals(ApiError.CODE_TIMEOUT, code)
        }
    }

    @Test
    fun plain_timeout_still_maps_to_generic_timeout_for_router_paths() {
        assertEquals(ApiError.CODE_TIMEOUT, ApiError.mapThrowable(java.util.concurrent.TimeoutException("x")).code)
    }
}
