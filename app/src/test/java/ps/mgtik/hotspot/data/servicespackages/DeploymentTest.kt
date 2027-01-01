package ps.mgtik.hotspot.data.servicespackages

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.core.network.RouterApi
import ps.mgtik.hotspot.core.network.RouterConnectionType
import ps.mgtik.hotspot.core.result.ApiError
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.domain.servicespackages.*
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.ServerSocket
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.concurrent.thread

private val REQUEST = CatalogRequest("6.49.23", "mmips")
private val NPK = OfficialPackageSource.NPK_MAGIC + ByteArray(100) { it.toByte() }

private fun zip(vararg entries: Pair<String, ByteArray>): ByteArray = ByteArrayOutputStream().also { out ->
    ZipOutputStream(out).use { z -> entries.forEach { (n, b) -> z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() } }
}.toByteArray()

private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

private fun tempDir() = File.createTempFile("svcpkg", "").let { it.delete(); it.mkdirs(); it }

private fun source(archive: ByteArray, checksum: String? = sha(archive), dir: File = tempDir()) = OfficialPackageSource(dir, UrlOpener { url ->
    val body = if (url.endsWith(".sha256")) checksum?.let { "$it  x.zip".toByteArray() } else archive
    body?.let { ByteArrayInputStream(it) to it.size.toLong() }
})

class CatalogTest {
    @Test
    fun onlyMatchingVersionAndArchitecture() {
        assertEquals("dude", PackageCatalog.packageName("dude-6.49.23-mmips.npk", REQUEST))
        listOf("dude-6.49.23-arm.npk", "dude-6.49.22-mmips.npk", "../x-6.49.23-mmips.npk", "dude.npk").forEach {
            assertEquals(it, null, PackageCatalog.packageName(it, REQUEST))
        }
        assertEquals("x86", PackageCatalog.archOf("x86_64"))
        assertEquals(null, PackageCatalog.archOf("riscv"))
        assertEquals("https://download.mikrotik.com/routeros/6.49.23/all_packages-mmips-6.49.23.zip", REQUEST.zipUrl)
    }

    @Test
    fun spaceAndInstalledChecks() {
        val dude = CatalogPackage("dude", "dude-6.49.23-mmips.npk", 1_000_000)
        val installed = listOf(RouterPackage("system", "6.49.23", false, false, null, null))
        assertEquals(InstallBlock.NOT_ENOUGH_SPACE, PackageCatalog.check(listOf(dude), installed, 1_200_000))
        assertEquals(InstallBlock.SPACE_UNKNOWN, PackageCatalog.check(listOf(dude), installed, null))
        assertEquals(null, PackageCatalog.check(listOf(dude), installed, 3_000_000))
        assertEquals(InstallBlock.ALREADY_INSTALLED, PackageCatalog.check(listOf(dude.copy(name = "system")), installed, 3_000_000))
    }

    @Test
    fun downloadVerifiesChecksumAndNpk() = runBlocking {
        val bytes = zip("dude-6.49.23-mmips.npk" to NPK, "bad-6.49.23-mmips.npk" to byteArrayOf(1, 2, 3, 4, 5))
        val source = source(bytes)
        val archive = source.fetch(REQUEST)
        assertTrue(archive.checksumVerified)
        assertArrayEquals(NPK, source.extract(archive, archive.packages.first { it.name == "dude" }).readBytes())
        assertTrue(runCatching { source.extract(archive, archive.packages.first { it.name == "bad" }) }.isFailure)
        assertTrue(runCatching { source(bytes, "0".repeat(64)).fetch(REQUEST) }.exceptionOrNull() is ChecksumMismatch)
        assertEquals(false, source(bytes, checksum = null).fetch(REQUEST).checksumVerified)
    }

    /** خادم FTP محلي حقيقي على مقبس، يتحقق من البروتوكول لا من سلوك RouterOS. */
    @Test
    fun ftpUploadsBytes() {
        val control = ServerSocket(0)
        val data = ServerSocket(0)
        val received = ByteArrayOutputStream()
        val server = thread {
            control.accept().use { s ->
                val input = s.getInputStream().bufferedReader()
                fun send(line: String) { s.getOutputStream().write("$line\r\n".toByteArray()); s.getOutputStream().flush() }
                send("220-hello"); send("220 ready")
                while (true) {
                    val line = input.readLine() ?: break
                    when (line.substringBefore(' ')) {
                        "USER" -> send("331 password")
                        "PASS" -> send("230 ok")
                        "TYPE" -> send("200 ok")
                        "PASV" -> send("227 Entering Passive Mode (10,9,9,9,${data.localPort / 256},${data.localPort % 256})")
                        "STOR" -> {
                            send("150 go")
                            data.accept().use { it.getInputStream().copyTo(received) }
                            send("226 done")
                        }
                        else -> break
                    }
                }
            }
        }
        val file = File(tempDir(), "a.npk").apply { writeBytes(NPK) }
        FtpClient("127.0.0.1", control.localPort, 3_000).use { it.login("admin", "p"); it.upload(file, "a.npk") }
        server.join(3_000)
        assertArrayEquals(NPK, received.toByteArray())
        control.close(); data.close()
    }
}

private class StagingRouter : RouterApi {
    override val kind = RouterConnectionType.API
    override val port = 8728
    val ftp = mutableMapOf(".id" to "*1", "name" to "ftp", "port" to "21", "disabled" to "true")
    val files = mutableMapOf<String, Long>()
    val installed = mutableListOf("system")
    var uptime = 1000L
    var reboots = 0
    var installOnReboot = true
    var freeSpace = 5_000_000L

    private fun json(m: Map<String, String>) = JsonObject(m.mapValues { JsonPrimitive(it.value) })

    override suspend fun print(path: String, query: Map<String, String>, props: List<String>): List<JsonObject> = when (path) {
        "/ip/service" -> listOf(json(ftp))
        "/system/resource" -> listOf(json(mapOf("version" to "6.49.23 (long-term)", "architecture-name" to "mmips", "uptime" to "${uptime}s", "free-hdd-space" to "$freeSpace")))
        "/system/package" -> installed.map { json(mapOf("name" to it, "version" to "6.49.23")) }
        "/file" -> files.map { json(mapOf(".id" to it.key, "name" to it.key, "size" to "${it.value}")) }
        else -> emptyList()
    }

    override suspend fun set(path: String, ref: String, attrs: Map<String, Any?>) { attrs.forEach { (k, v) -> ftp[k] = "$v" } }
    override suspend fun remove(path: String, ref: String) = files.remove(ref) != null
    override suspend fun action(path: String, action: String, ref: String?) {
        if (action != "reboot") return
        reboots++
        uptime = 5
        if (installOnReboot) files.keys.forEach { installed += it.substringBefore('-') }
        files.clear()
    }
    override suspend fun add(path: String, attrs: Map<String, Any?>) = error("unused")
    override fun close() = Unit
}

class DeploymentEngineTest {
    private val router = StagingRouter()
    private val session = object : RouterSession {
        override val useSsl = false
        override suspend fun <T> run(longRunning: Boolean, block: suspend (RouterApi) -> T): AppResult<T> = try {
            AppResult.Success(block(router))
        } catch (e: java.io.IOException) {
            AppResult.Error(ApiError("ERR_NETWORK_UNAVAILABLE", e.message.orEmpty()))
        }
    }
    private var failUploads = false
    private var truncate = false
    private val engine = DeploymentEngine(
        ServicesPackagesEngine(record = {}, verifyDelaysMs = listOf(0)),
        uploader = { _, file, _ ->
            check(router.ftp["disabled"] == "false")
            router.files[file.name] = if (truncate || failUploads) 3 else file.length()
            if (failUploads) throw java.io.IOException("connection reset")
        },
        record = {}, reconnectDelaysMs = listOf(0, 0)
    )
    private val pkg = CatalogPackage("dude", "dude-6.49.23-mmips.npk", NPK.size.toLong())
    private val files = listOf(pkg to File(tempDir(), pkg.fileName).apply { writeBytes(NPK) })
    private val archive = DownloadedArchive(REQUEST, File("unused"), true, listOf(pkg))

    private fun stage(allowFtp: Boolean = true) = runBlocking { engine.stage(session, archive, files, allowFtp) }

    @Test
    fun stagesRestoresFtpThenInstallsAfterReboot() {
        val staged = stage() as StageResult.Staged
        assertEquals("true", router.ftp["disabled"])
        assertEquals(0, router.reboots)
        assertEquals(InstallResult.Installed, runBlocking { engine.install(session, staged.files, "6.49.23") })
        assertEquals(1, router.reboots)
    }

    @Test
    fun ftpNeedsConsent() {
        assertEquals(DeployFailure.FtpDisabled, (stage(allowFtp = false) as StageResult.Failed).reason)
        assertTrue(router.files.isEmpty())
    }

    @Test
    fun brokenTransferRemovesPartialFileAndRestoresFtp() {
        failUploads = true
        val result = stage() as StageResult.Failed
        assertEquals(DeployStep.TRANSFER, result.step)
        assertTrue(router.files.isEmpty())
        assertEquals("true", router.ftp["disabled"])
        assertEquals(false, result.ftpLeftEnabled)
    }

    @Test
    fun sizeMismatchFails() {
        truncate = true
        assertEquals(DeployFailure.FileMismatch(pkg.fileName), (stage() as StageResult.Failed).reason)
        assertTrue(router.files.isEmpty())
    }

    @Test
    fun noSpaceSendsNothing() {
        router.freeSpace = 1000
        assertEquals(DeployFailure.Blocked(InstallBlock.NOT_ENOUGH_SPACE), (stage() as StageResult.Failed).reason)
    }

    @Test
    fun rebootWithoutPackageIsNotSuccess() {
        router.installOnReboot = false
        val staged = stage() as StageResult.Staged
        val result = runBlocking { engine.install(session, staged.files, "6.49.23") }
        assertEquals(listOf("dude"), (result as InstallResult.NotInstalled).missing)
    }

    @Test
    fun uptimeParses() = assertEquals(694_861L, DeploymentEngine.parseUptime("1w1d1h1m1s"))
}
