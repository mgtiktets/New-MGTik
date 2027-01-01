package ps.mgtik.hotspot.ops.android

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.FileProvider
import ps.mgtik.hotspot.BuildConfig
import ps.mgtik.hotspot.ops.data.ExportFormat
import ps.mgtik.hotspot.ops.export.PackageMeta
import ps.mgtik.hotspot.ops.export.PackageResult
import java.io.File

/**
 * يكتب الحزمة إلى cacheDir/exports (مسار مغطّى في file_paths.xml) ويبني نية المشاركة. الملف محلي ومؤقت:
 * تُحذف الصادرات القديمة عند كل تصدير، فلا تتراكم نسخ تحوي بيانات تشغيلية على القرص.
 */
object DiagnosticExporter {
    fun meta(scope: String, nowMs: Long) = PackageMeta(
        appVersion = BuildConfig.VERSION_NAME, androidSdk = Build.VERSION.SDK_INT, device = "${Build.MANUFACTURER} ${Build.MODEL}", generatedAtMs = nowMs, scope = scope
    )

    fun write(context: Context, format: ExportFormat, result: PackageResult, nowMs: Long): File {
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        dir.listFiles()?.forEach { f -> if (f.name.startsWith("mgtik-diagnostic-")) runCatching { f.delete() } }
        val file = File(dir, "mgtik-diagnostic-$nowMs.${format.extension}")
        file.writeText(result.content, Charsets.UTF_8)
        return file
    }

    fun shareIntent(context: Context, file: File, format: ExportFormat): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        return Intent.createChooser(
            Intent(Intent.ACTION_SEND).setType(format.mime).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null
        )
    }
}
