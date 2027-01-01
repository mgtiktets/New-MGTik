package ps.mgtik.hotspot.ui.screens

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.ui.theme.Dimens

/** لوحة المعاينة: صفحة Login نموذجية + الإعلان. التبديل هاتف/عريض وإعادة التشغيل، مع تنبيه أن المعاينة ليست إثبات تركيب. */
@Composable
fun AdPreviewPanel(html: String) {
    var phone by remember { mutableStateOf(true) }
    var replay by remember { mutableStateOf(0) }
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
        Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM), verticalAlignment = Alignment.CenterVertically) {
            FilterChip(selected = phone, onClick = { phone = true }, label = { Text(stringResource(R.string.ads_view_phone)) })
            FilterChip(selected = !phone, onClick = { phone = false }, label = { Text(stringResource(R.string.ads_view_wide)) })
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { replay += 1 }) { Text(stringResource(R.string.ads_replay)) }
        }
        Box(Modifier.fillMaxWidth().height(380.dp), contentAlignment = Alignment.TopCenter) {
            val size = if (phone) Modifier.widthIn(max = 360.dp).fillMaxWidth() else Modifier.fillMaxWidth()
            AdPreviewWebView(html, replay, size.fillMaxHeight().border(1.dp, MaterialTheme.colorScheme.outline))
        }
        Text(
            stringResource(R.string.ads_preview_note),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** WebView للمعاينة فقط: لا وصول لملفات الجهاز، والروابط تُفتح في المتصفح الخارجي (لاختبار الأزرار) لا داخل المعاينة. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun AdPreviewWebView(html: String, replayKey: Int, modifier: Modifier) {
    val context = LocalContext.current
    val holder = remember { arrayOfNulls<WebView>(1) }
    DisposableEffect(Unit) { onDispose { holder[0]?.destroy(); holder[0] = null } }
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            WebView(ctx).apply {
                settings.javaScriptEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                setBackgroundColor(android.graphics.Color.WHITE)
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                        val uri: Uri? = request?.url
                        if (uri != null && (uri.scheme == "http" || uri.scheme == "https")) {
                            try { context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) { }
                        }
                        return true
                    }
                }
                holder[0] = this
            }
        },
        update = { wv ->
            val sig = html.hashCode() * 31 + replayKey
            if (wv.tag != sig) {
                wv.tag = sig
                wv.loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
            }
        }
    )
}
