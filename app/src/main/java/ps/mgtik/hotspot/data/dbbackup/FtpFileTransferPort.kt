package ps.mgtik.hotspot.data.dbbackup

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ps.mgtik.hotspot.domain.dbbackup.*
import ps.mgtik.hotspot.domain.repository.IRouterStateManager
import java.io.InputStream
import java.io.OutputStream
import javax.inject.Inject
import javax.inject.Singleton

/**
 * نقل ملفات .umb عبر FTP الراوتر (خدمة ftp في /ip service، وسياسة المستخدم تتضمن ftp وread وwrite). بيانات الدخول هي نفسها
 * المحفوظة للراوتر. FTP غير مشفّر: على الشبكة المحلية فقط. لا نُفعّل الخدمة تلقائياً (لا تعديل صامت لإعدادات الراوتر)؛
 * الخطأ [DbErr.FTP_UNREACHABLE] يوجّه المستخدم لتفعيلها.
 */
@Singleton
class FtpFileTransferPort @Inject constructor(
    private val routerState: IRouterStateManager,
    private val settings: SettingsPort
) : FileTransferPort {

    private fun client(): FtpClient {
        val c = routerState.status.value.config
        if (c.host.isBlank()) throw DbBackupException(DbErr.NOT_CONNECTED, "router is not configured")
        return FtpClient(c.host, settings.get().ftpPort, c.username, c.password)
    }

    override suspend fun download(fileName: String, sink: OutputStream, offset: Long, onProgress: (Long) -> Unit) =
        withContext(Dispatchers.IO) { client().use { it.connect(); it.retrieve(fileName, sink, offset, onProgress); Unit } }

    override suspend fun upload(fileName: String, source: InputStream, onProgress: (Long) -> Unit) =
        withContext(Dispatchers.IO) { client().use { it.connect(); it.store(fileName, source, onProgress); Unit } }

    override suspend fun append(fileName: String, source: InputStream, onProgress: (Long) -> Unit) =
        withContext(Dispatchers.IO) { client().use { it.connect(); it.store(fileName, source, onProgress, append = true); Unit } }

    override suspend fun makeDirectory(path: String) =
        withContext(Dispatchers.IO) { client().use { it.connect(); it.mkdir(path); Unit } }

    override suspend fun rename(from: String, to: String) =
        withContext(Dispatchers.IO) { client().use { it.connect(); it.rename(from, to) } }
}
