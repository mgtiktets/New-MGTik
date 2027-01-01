package ps.mgtik.hotspot.ui.screens

import ps.mgtik.hotspot.domain.network.SpeedTestMath
import ps.mgtik.hotspot.domain.network.Balancing
import ps.mgtik.hotspot.domain.network.BalanceKind
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.data.network.NetEventEntity
import ps.mgtik.hotspot.data.network.NetworkEngine
import ps.mgtik.hotspot.data.network.ProviderCheck
import ps.mgtik.hotspot.data.network.ProvidersState
import ps.mgtik.hotspot.data.network.WanCheckState
import ps.mgtik.hotspot.domain.network.IspIdentity
import ps.mgtik.hotspot.domain.network.NetAdvisor
import ps.mgtik.hotspot.domain.network.WanLink
import ps.mgtik.hotspot.domain.network.WanState
import ps.mgtik.hotspot.ui.components.center.InfoRow
import ps.mgtik.hotspot.ui.components.center.Metric
import ps.mgtik.hotspot.ui.components.center.MetricRow
import ps.mgtik.hotspot.ui.components.center.SectionCard
import ps.mgtik.hotspot.ui.components.center.Tone
import ps.mgtik.hotspot.ui.theme.Dimens
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.log10

private fun speed(v: Double) = String.format(Locale.ENGLISH, "%.1f", v)

/** شاشة اختبار السرعة: العدّاد، ثم هوية المسار الحالي، ثم بطاقة لكل مزود. */
@Composable
internal fun SpeedTestContent(
    checks: WanCheckState, providers: ProvidersState, wans: List<WanLink>, wanStates: Map<String, WanState>,
    history: List<NetEventEntity>, notice: String?, balancing: Balancing,
    onSpeed: () -> Unit, onWanSpeed: (String) -> Unit, onDns: () -> Unit, onIdentity: () -> Unit,
    onCheck: (String) -> Unit, onCheckAll: () -> Unit
) {
    var confirm by remember { mutableStateOf(false) }
    var pendingWan by remember { mutableStateOf<String?>(null) }
    val busy = providers.byWan.values.any { it.checking }
    val streams = SpeedTestMath.streams(balancing.kind, wans.size)

    Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
        SectionCard(stringResource(R.string.spt_title), icon = Icons.Default.Speed) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
                Gauge(checks)
                MetricRow(listOf(
                    Metric("↑ " + stringResource(R.string.ui_upload), checks.speed?.uploadMbps?.let { speed(it) + " Mbps" } ?: "—"),
                    Metric(stringResource(R.string.spt_latency), checks.speed?.latencyMs?.let { "$it ms" } ?: "—")
                ))
                checks.speed?.let { s -> InfoRow(stringResource(R.string.spt_carrier), s.wan ?: stringResource(R.string.net_chk_unknown_wan)) }
                if (!checks.speedRunning && checks.speed != null && checks.speed.uploadMbps == null) Text(stringResource(R.string.net_chk_upload_failed))
                if (checks.speedFailed) Text(stringResource(R.string.net_chk_speed_failed), color = MaterialTheme.colorScheme.error)
                notice?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Button(
                    onClick = { confirm = true },
                    enabled = !checks.running,
                    shape = CircleShape,
                    modifier = Modifier.size(148.dp)
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        androidx.compose.material.icons.Icons.Default.Speed.let {
                            androidx.compose.material3.Icon(imageVector = it, contentDescription = null, modifier = Modifier.size(30.dp))
                        }
                        Text(stringResource(if (checks.speed == null) R.string.spt_start else R.string.spt_again), textAlign = TextAlign.Center)
                    }
                }
            }
        }

        if (balancing.bySourceOnly) Text(stringResource(R.string.spt_pcc_source), color = MaterialTheme.colorScheme.error)

        SectionCard(stringResource(R.string.spt_identity), icon = Icons.Default.Badge) {
            providers.phonePath?.let { IdentityRows(it) }
            if (providers.identityFailed) Text(stringResource(R.string.spt_identity_failed), color = MaterialTheme.colorScheme.error)
            if (providers.identityLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(stringResource(R.string.spt_identity_note), style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = onIdentity, enabled = !providers.identityLoading) { Text(stringResource(R.string.spt_identity_fetch)) }
        }

        if (wans.isEmpty()) Text(stringResource(R.string.net_no_wan))
        else {
            Text(stringResource(R.string.spt_providers), style = MaterialTheme.typography.titleMedium)
            if (wans.size > 1) OutlinedButton(onClick = onCheckAll, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.spt_check_all))
            }
            wans.forEach { wan ->
                val last = history.filter { it.kind == NetworkEngine.SPEED_TEST && it.subject == wan.iface }.maxByOrNull { it.atMs }
                ProviderCard(wan, providers.byWan[wan.iface], wanStates[wan.iface] ?: WanState.UNVERIFIED, last, !busy && !checks.running, { onCheck(wan.iface) }, { pendingWan = wan.iface })
            }
            Text(stringResource(R.string.spt_providers_note), style = MaterialTheme.typography.bodySmall)
        }

        SectionCard(stringResource(R.string.net_chk_title), icon = Icons.Default.Public) {
            if (checks.publicIpRead) Text(checks.publicIp?.let { stringResource(R.string.net_chk_public_ip, it) } ?: stringResource(R.string.net_chk_no_public_ip))
            checks.dns?.let { d ->
                Text(
                    if (d.answered) stringResource(R.string.net_chk_dns_ok, d.millis) else stringResource(R.string.net_chk_dns_fail),
                    color = if (d.answered) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error
                )
            }
            if (checks.dnsSkipped) Text(stringResource(R.string.net_chk_dns_skipped))
            TextButton(enabled = !checks.running, onClick = onDns) { Text(stringResource(R.string.net_chk_dns_button)) }
        }
    }

    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text(stringResource(R.string.net_chk_speed_button)) },
        text = {
            // الحد الأقصى: 5MB تنزيل + 1MB رفع لكل اتصال متوازٍ
            Text(if (streams == 1) stringResource(R.string.net_chk_speed_confirm) else stringResource(R.string.spt_confirm_multi, streams, streams * 6))
        },
        confirmButton = { TextButton(onClick = { confirm = false; onSpeed() }) { Text(stringResource(R.string.spt_start)) } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.net_cancel)) } }
    )

    pendingWan?.let { iface ->
        AlertDialog(
            onDismissRequest = { pendingWan = null },
            title = { Text("اختبار سرعة مستقل") },
            text = {
                Text("سيتم تعطيل واجهات WAN الأخرى مؤقتاً أثناء اختبار $iface. يُسلّح التطبيق حارس استعادة داخل الراوتر؛ يعيد الواجهات بعد مهلة 3 دقائق، مع احتمال تأخير التنفيذ حتى 10 ثوانٍ، حتى إذا أُغلق التطبيق أو انقطع. قد يتأثر اتصال المستخدمين خلال الاختبار. لا تتابع إذا كانت الواجهة المختبرة أو المعطّلة تخدم اتصال الإدارة أو خدمات حساسة.")
            },
            confirmButton = {
                TextButton(onClick = { pendingWan = null; onWanSpeed(iface) }) {
                    Text("متابعة الاختبار")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingWan = null }) { Text(stringResource(R.string.net_cancel)) }
            }
        )
    }
}

/** قوس بمقياس لوغاريتمي حتى 1000 Mbps، فتبقى السرعات الصغيرة مقروءة. */
@Composable
private fun Gauge(checks: WanCheckState) {
    val value = checks.speed?.mbps
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val arc = MaterialTheme.colorScheme.primary
    val fraction = value?.let { (log10(1 + it) / log10(1001.0)).toFloat().coerceIn(0f, 1f) } ?: 0f
    Box(Modifier.size(200.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(200.dp)) {
            val width = 14.dp.toPx()
            val box = Size(size.width - width, size.height - width)
            val corner = Offset(width / 2, width / 2)
            val stroke = Stroke(width, cap = StrokeCap.Round)
            drawArc(track, 135f, 270f, false, corner, box, style = stroke)
            if (fraction > 0f) drawArc(arc, 135f, 270f * fraction, false, corner, box, style = stroke)
        }
        if (checks.speedRunning) CircularProgressIndicator(Modifier.size(164.dp), strokeWidth = 3.dp)
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(value?.let { speed(it) } ?: "—", style = MaterialTheme.typography.displayLarge)
            Text("Mbps ↓", style = MaterialTheme.typography.labelMedium)
            if (checks.speedRunning) Text(
                stringResource(if (value == null) R.string.spt_phase_down else R.string.spt_phase_up),
                style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun IdentityRows(id: IspIdentity) {
    InfoRow(stringResource(R.string.spt_isp), id.isp ?: "—")
    InfoRow(stringResource(R.string.spt_ip), id.ip)
    id.asn?.let { InfoRow("ASN", "AS$it") }
    listOfNotNull(id.city, id.country).takeIf { it.isNotEmpty() }?.let { InfoRow(stringResource(R.string.spt_location), it.joinToString("، ")) }
}

@Composable
private fun ProviderCard(wan: WanLink, check: ProviderCheck?, state: WanState, last: NetEventEntity?, canCheck: Boolean, onCheck: () -> Unit, onWanSpeed: () -> Unit) {
    val tone = when {
        NetAdvisor.isDown(state) -> Tone.BAD
        state == WanState.ONLINE -> Tone.GOOD
        else -> Tone.OFF
    }
    SectionCard(
        wan.iface, icon = Icons.Default.Public, subtitle = check?.identity?.isp ?: wan.gateway,
        status = stringResource(wanStateText(state)), tone = tone, accent = true
    ) {
        check?.identity?.let { IdentityRows(it) }
        InfoRow(
            stringResource(R.string.spt_last_speed),
            last?.let { speed(it.value / 1000.0) + " Mbps · " + SimpleDateFormat("MM-dd HH:mm", Locale.ENGLISH).format(Date(it.atMs)) }
                ?: stringResource(R.string.spt_never)
        )
        check?.sites?.forEach { r ->
            val loss = r.lossPercent
            InfoRow(
                r.name,
                when {
                    loss == null -> stringResource(R.string.spt_site_unknown)
                    r.received == 0 -> stringResource(R.string.spt_site_no_reply)
                    else -> stringResource(R.string.spt_site_result, r.avgMs?.let { Math.round(it).toString() } ?: "—", loss)
                }
            )
        }
        if (check?.checking == true) LinearProgressIndicator(Modifier.fillMaxWidth())
        OutlinedButton(onClick = onCheck, enabled = canCheck, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.spt_check_provider))
        }
        OutlinedButton(onClick = onWanSpeed, enabled = canCheck, modifier = Modifier.fillMaxWidth()) {
            Text("اختبار سرعة مستقل لهذا المزود")
        }
    }
}
