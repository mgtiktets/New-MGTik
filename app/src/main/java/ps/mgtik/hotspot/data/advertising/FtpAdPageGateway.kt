package ps.mgtik.hotspot.data.advertising

import ps.mgtik.hotspot.core.network.RouterApi
import ps.mgtik.hotspot.core.network.RouterConnectionManager
import ps.mgtik.hotspot.core.network.RouterOpKind
import ps.mgtik.hotspot.core.network.string
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.domain.advertising.*
import ps.mgtik.hotspot.domain.dbbackup.DbBackupException
import ps.mgtik.hotspot.domain.dbbackup.DbErr
import ps.mgtik.hotspot.domain.dbbackup.FileTransferPort
import ps.mgtik.hotspot.domain.repository.IRouterStateManager
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import javax.inject.Inject
import javax.inject.Singleton

/**
 * بوابة ملف Login على الراوتر. لا اتصال جديد: القراءة الوصفية فوق [RouterConnectionManager] (نفس مسار HotspotSource/RouterBackupService)،
 * ونقل المحتوى عبر [FileTransferPort] (FTP الراوتر نفسه المستعمل لنسخ User Manager). لا نفعّل خدمة FTP تلقائياً.
 */
@Singleton
class FtpAdPageGateway @Inject constructor(
    private val conn: RouterConnectionManager,
    private val routerState: IRouterStateManager,
    private val transfer: FileTransferPort
) : AdPageGateway {

    override fun routerKey(): String = routerState.status.value.config.host

    override suspend fun resolveLogin(): AdLoginResolver.Resolution = op { api ->
        val servers = api.print("/ip/hotspot").map {
            HotspotServerRow(it.string("name").orEmpty(), it.string("profile").orEmpty(), it.string("disabled") == "true")
        }.filter { it.name.isNotBlank() }
        val profiles = api.print("/ip/hotspot/profile").map {
            HotspotProfileRow(it.string("name").orEmpty(), it.string("html-directory").orEmpty(), it.string("html-directory-override").orEmpty())
        }
        val existing = AdLoginResolver.expectedPaths(servers, profiles).keys.filter { p ->
            api.print("/file", query = mapOf("name" to p), props = listOf("name", "size")).any { it.string("name") == p }
        }.toSet()
        AdLoginResolver.resolve(servers, profiles, existing)
    }

    override suspend fun read(path: String): ByteArray {
        requireSafe(path)
        val out = CappedSink(AdPageEngine.MAX_PAGE_BYTES)
        try { transfer.download(path, out, 0) { } } catch (e: DbBackupException) { throw mapFtp(e) }
        return out.toByteArray()
    }

    override suspend fun write(path: String, bytes: ByteArray) {
        requireSafe(path)
        try { transfer.upload(path, ByteArrayInputStream(bytes)) { } } catch (e: DbBackupException) { throw mapFtp(e) }
    }

    private fun requireSafe(path: String) {
        if (!AdLoginResolver.isSafePath(path)) throw AdException(AdErr.INVALID, "unsafe file path")
    }

    private fun mapFtp(e: DbBackupException): AdException = when (e.code) {
        DbErr.NOT_CONNECTED, DbErr.FTP_UNREACHABLE -> AdException(AdErr.NOT_CONNECTED, e.message ?: "router unreachable", true, e)
        DbErr.TRANSFER -> AdException(AdErr.TRANSFER, e.message ?: "transfer failed", e.retryable, e)
        else -> AdException(AdErr.ROUTER, e.message ?: "router error", e.retryable, e)
    }

    private suspend fun <T> op(block: suspend (RouterApi) -> T): T {
        val config = routerState.status.value.config.takeIf { it.host.isNotBlank() }
            ?: throw AdException(AdErr.NOT_CONNECTED, "router is not configured")
        return when (val r = conn.execute(config, kind = RouterOpKind.STANDARD, block = block)) {
            is AppResult.Success -> r.data
            is AppResult.Error -> throw AdException(if (r.error.retryable) AdErr.NOT_CONNECTED else AdErr.ROUTER, r.error.message, r.error.retryable)
            is AppResult.Loading -> throw AdException(AdErr.ROUTER, "router busy", true)
        }
    }

    /** يقطع التنزيل إن تجاوز الحدّ بدل تحميل ملف ضخم في الذاكرة. */
    private class CappedSink(private val max: Int) : OutputStream() {
        private val buf = ByteArrayOutputStream()
        override fun write(b: Int) { check(1); buf.write(b) }
        override fun write(b: ByteArray, off: Int, len: Int) { check(len); buf.write(b, off, len) }
        private fun check(add: Int) { if (buf.size() + add > max) throw AdException(AdErr.TOO_LARGE, "file is larger than $max bytes") }
        fun toByteArray(): ByteArray = buf.toByteArray()
    }
}
