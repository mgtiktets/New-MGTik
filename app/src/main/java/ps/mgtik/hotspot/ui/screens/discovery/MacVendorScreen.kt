package ps.mgtik.hotspot.ui.screens.discovery

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeviceUnknown
import ps.mgtik.hotspot.ui.designsystem.MgtikButton
import ps.mgtik.hotspot.ui.designsystem.MgtikFilterChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.ui.components.chips.MgtikStatusChip
import ps.mgtik.hotspot.ui.components.chips.StatusTone
import ps.mgtik.hotspot.ui.designsystem.MgtikEmptyStateWithAction
import ps.mgtik.hotspot.ui.designsystem.MgtikErrorState
import ps.mgtik.hotspot.ui.designsystem.MgtikOfflineBanner
import ps.mgtik.hotspot.ui.designsystem.MgtikSkeletonList
import ps.mgtik.hotspot.ui.designsystem.MgtikMono
import ps.mgtik.hotspot.ui.theme.Dimens

/**
 * MAC Vendor Intelligence: حالة قاعدة IEEE المحلية + نتائج كل MAC (OUI، الكتلة، الشركة المسجَّلة، المصنِّع الفعلي، المصدر، التحقق).
 * الفرق بين «المسجَّلة» و«الفعلية» يُظهَر صراحةً ولا يُدمج في اسم واحد.
 */
@Composable
fun MacVendorScreen(
    state: ScreenState,
    records: List<VendorRecord>,
    ouiSource: String,
    ouiUpdatedAt: String?,
    updating: Boolean,
    updateMessage: String?,
    onUpdate: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    when (state) {
        ScreenState.LOADING -> { Column(modifier.padding(Dimens.ScreenHorizontalPadding)) { MgtikSkeletonList(count = 5) }; return }
        ScreenState.ERROR -> { MgtikErrorState(stringResource(R.string.nd_err_title), modifier.fillMaxSize(), stringResource(R.string.nd_err_msg), onRetry); return }
        else -> Unit
    }
    val data = if (state == ScreenState.EMPTY) emptyList() else records
    var onlyDiff by rememberSaveable { mutableStateOf(false) }
    var expanded by rememberSaveable { mutableStateOf<String?>(null) }
    val shown = if (onlyDiff) data.filter { it.differs } else data

    LazyColumn(modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(Dimens.ScreenHorizontalPadding), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
        if (state == ScreenState.OFFLINE) item { MgtikOfflineBanner() }
        item {
            SectionCard(stringResource(R.string.nd_vdb_title)) {
                KeyValue(stringResource(R.string.nd_vdb_source), ouiSource)
                KeyValue(stringResource(R.string.nd_vdb_updated), ouiUpdatedAt)
                KeyValue(stringResource(R.string.nd_vdb_external), stringResource(R.string.nd_vdb_external_value))
                MgtikButton(text = if (updating) "جارٍ تحديث قاعدة IEEE…" else stringResource(R.string.nd_vdb_update), onClick = onUpdate, enabled = !updating, modifier = Modifier.fillMaxWidth(), loading = updating)
                updateMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = if (it.startsWith("فشل") || it.startsWith("تعذر")) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary) }
                if (state == ScreenState.OFFLINE) Text("تحديث قاعدة IEEE لا يحتاج اتصال الراوتر؛ يحتاج اتصال إنترنت فقط.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        item {
            MgtikFilterChip(selected = onlyDiff, onClick = { onlyDiff = !onlyDiff }, label = stringResource(R.string.nd_vendor_diff_only))
        }
        if (shown.isEmpty()) item {
            MgtikEmptyStateWithAction(Icons.Default.DeviceUnknown, stringResource(R.string.nd_vendor_empty), hint = stringResource(R.string.nd_vendor_empty_hint), modifier = Modifier.fillMaxWidth())
        }
        items(shown, key = { it.mac }) { r ->
            Surface(
                modifier = Modifier.fillMaxWidth().clickable { expanded = if (expanded == r.mac) null else r.mac },
                shape = RoundedCornerShape(Dimens.RadiusMD), color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                        Text(r.mac, style = MaterialTheme.typography.bodyMedium, fontFamily = MgtikMono, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        MgtikStatusChip(stringResource(r.verify.label), when (r.verify) {
                            VendorVerify.VERIFIED -> StatusTone.SUCCESS
                            VendorVerify.CACHED_EXTERNAL -> StatusTone.WARNING
                            VendorVerify.UNVERIFIED -> StatusTone.WARNING
                            VendorVerify.NOT_ALLOCATED -> StatusTone.NEUTRAL
                        })
                    }
                    Text(r.registeredName ?: stringResource(R.string.nd_vendor_not_allocated), style = MaterialTheme.typography.bodyMedium)
                    if (r.differs) MgtikStatusChip(stringResource(R.string.nd_vendor_differs), StatusTone.INFO)
                    AnimatedVisibility(expanded == r.mac) {
                        Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                            KeyValue("OUI", r.oui, mono = true)
                            KeyValue(stringResource(R.string.nd_vendor_block), r.block)
                            KeyValue(stringResource(R.string.nd_vendor_registered), r.registeredName)
                            KeyValue(stringResource(R.string.nd_vendor_actual), r.actualMaker)
                            KeyValue(stringResource(R.string.nd_vdb_source), r.source)
                            KeyValue(stringResource(R.string.nd_vdb_updated), r.updated)
                            KeyValue("MAC", stringResource(r.macKind.label))
                            if (r.macKind == MacKind.LOCAL_RANDOM) Text(stringResource(R.string.nd_vendor_random_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (r.differs) Text(stringResource(R.string.nd_vendor_differs_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}