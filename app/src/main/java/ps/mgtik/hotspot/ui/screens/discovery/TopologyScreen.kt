package ps.mgtik.hotspot.ui.screens.discovery

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeviceUnknown
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.Router
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.ui.designsystem.MgtikEmptyStateWithAction
import ps.mgtik.hotspot.ui.designsystem.MgtikErrorState
import ps.mgtik.hotspot.ui.designsystem.MgtikOfflineBanner
import ps.mgtik.hotspot.ui.designsystem.MgtikSkeletonList
import ps.mgtik.hotspot.ui.theme.Dimens

/**
 * Evidence-led topology. Neighbor Discovery is an observed adjacency announcement, not proof of a
 * physical cable. Bridge Host is presented as a learned MAC location, never as a device-to-device
 * edge. Devices without a usable relation remain in inventory.
 */
@Composable
fun TopologyScreen(
    state: ScreenState,
    devices: List<DeviceUi>,
    onOpenDevice: (String) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    when (state) {
        ScreenState.LOADING -> {
            Column(modifier.padding(Dimens.ScreenHorizontalPadding)) { MgtikSkeletonList(count = 4) }
            return
        }
        ScreenState.ERROR -> {
            MgtikErrorState(stringResource(R.string.nd_err_title), modifier.fillMaxSize(), stringResource(R.string.nd_err_msg), onRetry)
            return
        }
        else -> Unit
    }

    val router = devices.firstOrNull { it.kind == Kind.ROUTER }
    if (router == null) {
        MgtikEmptyStateWithAction(
            Icons.Default.DeviceUnknown,
            stringResource(R.string.nd_topo_empty),
            hint = stringResource(R.string.nd_topo_empty_hint),
            modifier = modifier.fillMaxSize()
        )
        return
    }

    val observed = devices.filterNot { it.id == router.id }
    val neighbors = observed.filter { it.parentId == router.id && it.linkSource == Proto.NEIGHBOR }
    val neighborIds = neighbors.mapTo(mutableSetOf()) { it.id }
    val learned = observed.filter { it.attachmentPort != null }
    val unlinked = observed.filter { it.id !in neighborIds && it.attachmentPort == null }
    val infrastructure = observed.filter { it.kind in setOf(Kind.ACCESS_POINT, Kind.SWITCH, Kind.REPEATER, Kind.ROUTER) }
    val freshNeighbors = neighbors.count { it.linkAgeMin != null && it.linkAgeMin <= 5 }
    val staleNeighbors = neighbors.size - freshNeighbors

    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Dimens.ScreenHorizontalPadding),
        verticalArrangement = Arrangement.spacedBy(Dimens.SectionSpacing)
    ) {
        if (state == ScreenState.OFFLINE) MgtikOfflineBanner()

        SectionCard("نظرة عامة على البنية الشبكية") {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                SummaryMetric("أجهزة", observed.size.toString(), Modifier.weight(1f))
                SummaryMetric("بنية تحتية", infrastructure.size.toString(), Modifier.weight(1f))
                SummaryMetric("جيران", neighbors.size.toString(), Modifier.weight(1f))
            }
            Text(
                "العلاقات المعروضة مبنية على سجلات الراوتر. لا يتم استنتاج كابل أو مسار بين جهازين من عنوان IP أو MAC وحده.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        SectionCard("الراوتر ومصادر الرصد") {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                Icon(Icons.Default.Router, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(26.dp))
                Column(Modifier.weight(1f)) {
                    Text(router.displayName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(router.ip ?: router.mac ?: "عنوان الإدارة غير متوفر", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                ConnDot(router.conn)
            }
            Text(
                "مصادر العلاقات: Neighbor Discovery لإعلانات الجيران، وBridge Host لمواقع تعلّم عناوين MAC على المنافذ.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        SectionCard("أجهزة البنية التحتية") {
            Text(
                "نقاط الوصول والسويتشات والمكررات تُصنّف من أدلة الهوية المتاحة. ظهور الجهاز هنا لا يعني أن التطبيق قرأ عملاء Wi-Fi أو حالة الراديو؛ تُعرض هذه التفاصيل فقط عندما يوفر الجهاز بروتوكول إدارة وبيانات قابلة للقراءة.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (infrastructure.isEmpty()) {
                EvidenceEmpty("لم يتم تأكيد أجهزة بنية تحتية بعد.", "شغّل جولة اكتشاف، ووفّر بيانات الإدارة أو SNMP عند الحاجة، ثم راجع أدلة تعريف كل جهاز.")
            } else {
                infrastructure.groupBy { it.kind }.forEach { (kind, rows) ->
                    Text("${kind.name} · ${rows.size}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    rows.forEach { DeviceEvidenceCard(it, "تصنيف الجهاز: ${kind.name}") { onOpenDevice(it.id) } }
                }
            }
        }
        SectionCard("جيران أعلنوا عن أنفسهم") {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                SummaryMetric("آخر قراءة ≤ 5 د", freshNeighbors.toString(), Modifier.weight(1f))
                SummaryMetric("قراءة أقدم", staleNeighbors.toString(), Modifier.weight(1f))
            }
            Text(
                "هذه سجلات Neighbor Discovery المستلمة على واجهات الراوتر. الإعلان يثبت وجود جار ضمن نطاق البروتوكول، لكنه لا يثبت اتصالاً كابلياً مباشراً.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (neighbors.isEmpty()) {
                EvidenceEmpty("لا توجد إعلانات Neighbor محفوظة في آخر جولة.", "تحقق من تفعيل MNDP أو LLDP أو CDP على الأجهزة والواجهات، ومن صلاحيات قراءة /ip/neighbor.")
            } else {
                neighbors.groupBy { it.iface.ifBlank { "واجهة غير محددة" } }.toSortedMap().forEach { (iface, rows) ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                        Icon(Icons.Default.Lan, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                        Text(iface, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text("· ${rows.size}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    rows.forEach { DeviceEvidenceCard(it, "Neighbor Discovery · ${it.linkAgeMin?.let { age -> "آخر قراءة قبل ${age} د" } ?: "وقت الرصد غير متاح"}") { onOpenDevice(it.id) } }
                }
            }
        }

        SectionCard("أجهزة تعلّمها جدول Bridge Host") {
            Text(
                "عنوان MAC شوهد على المنفذ الموضح. قد يكون خلف سويتش أو نقطة وصول؛ لذلك لا نرسمه كوصلة مباشرة إلى الراوتر أو إلى جهاز آخر. قد يظهر الجهاز أيضاً في مجموعة الجيران إذا توفّر الدليلان معاً.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (learned.isEmpty()) {
                EvidenceEmpty("لا توجد مواقع MAC متاحة من Bridge Host.", "قد تكون قراءة /interface/bridge/host فارغة أو أن الأجهزة لم تُرصد في جدول الجسر.")
            } else {
                learned.groupBy { it.attachmentPort ?: "منفذ غير محدد" }.toSortedMap().forEach { (port, rows) ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                        Icon(Icons.Default.Lan, null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(18.dp))
                        Text(port, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text("· ${rows.size} MAC", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    rows.forEach { DeviceEvidenceCard(it, "Bridge Host · موقع تعلّم MAC") { onOpenDevice(it.id) } }
                }
            }
        }

        SectionCard("أجهزة دون علاقة طوبولوجية مؤكدة") {
            Text(
                "الأجهزة معروفة من ARP أو DHCP أو مصادر أخرى، لكن لا توجد حالياً أدلة كافية لربطها بواجهة أو جار. تبقى في سجل الأجهزة ولا تُحذف ولا تُربط تخميناً.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (unlinked.isEmpty()) {
                Text("لا توجد أجهزة غير مرتبطة حالياً.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                unlinked.forEach { DeviceRow(it) { onOpenDevice(it.id) } }
            }
        }
    }
}

@Composable
private fun SummaryMetric(label: String, value: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(Dimens.RadiusMD),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(Modifier.padding(Dimens.SpaceSM), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun EvidenceEmpty(title: String, hint: String) {
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
        Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
        Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun DeviceEvidenceCard(device: DeviceUi, evidence: String, onClick: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        shape = RoundedCornerShape(Dimens.RadiusMD),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            Modifier.padding(Dimens.SpaceMD),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)
        ) {
            Icon(device.kind.icon(), null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(device.displayName, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                Text(listOfNotNull(device.ip, device.mac).joinToString(" · ").ifBlank { "العناوين غير متوفرة" }, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(evidence, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
                device.topologyEvidence.forEach { relation ->
                    Text("${relation.layer} · ${(relation.confidence * 100).toInt()}% · ${relation.source.code}",
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
                    Text(relation.explanation, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                device.remoteInterface?.takeIf { it.isNotBlank() }?.let {
                    Text("واجهة الجهاز المعلنة: $it", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            ConnDot(device.conn)
        }
    }
}
