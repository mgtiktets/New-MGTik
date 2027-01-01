package ps.mgtik.hotspot.ui.screens.discovery

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeviceUnknown
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.ui.designsystem.MgtikEmptyStateWithAction
import ps.mgtik.hotspot.ui.designsystem.MgtikErrorState
import ps.mgtik.hotspot.ui.designsystem.MgtikOfflineBanner
import ps.mgtik.hotspot.ui.designsystem.MgtikSkeletonList
import ps.mgtik.hotspot.ui.theme.Dimens

private const val NODE_H = 56f
private const val LEVEL_GAP = 104f

private data class Edge(val from: Pair<Float, Float>, val to: Pair<Float, Float>, val confirmed: Boolean)

/**
 * Topology: solid links are direct Neighbor Discovery announcements. Bridge Host entries are shown separately as learned MAC locations.
 */
@Composable
fun TopologyScreen(state: ScreenState, devices: List<DeviceUi>, onOpenDevice: (String) -> Unit, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    when (state) {
        ScreenState.LOADING -> { Column(modifier.padding(Dimens.ScreenHorizontalPadding)) { MgtikSkeletonList(count = 4) }; return }
        ScreenState.ERROR -> { MgtikErrorState(stringResource(R.string.nd_err_title), modifier.fillMaxSize(), stringResource(R.string.nd_err_msg), onRetry); return }
        else -> Unit
    }
    val router = devices.firstOrNull { it.kind == Kind.ROUTER }
    if (state == ScreenState.EMPTY || router == null) {
        MgtikEmptyStateWithAction(Icons.Default.DeviceUnknown, stringResource(R.string.nd_topo_empty), hint = stringResource(R.string.nd_topo_empty_hint), modifier = modifier.fillMaxSize())
        return
    }
    // Only Neighbor Discovery proves an adjacent device. Bridge Host only shows where a MAC was learned.
    val level2 = devices.filter { it.parentId == router.id && it.linkSource == Proto.NEIGHBOR }
    val directIds = level2.map { it.id }.toSet()
    val attached = devices.filter { it.id !in directIds && it.attachmentPort != null }
    val placed = setOf(router.id) + directIds
    val unlinked = devices.filter { it.id !in placed && it.attachmentPort == null }
    val ifaces = level2.map { it.iface }.distinct()

    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Dimens.ScreenHorizontalPadding), verticalArrangement = Arrangement.spacedBy(Dimens.SectionSpacing)) {
        if (state == ScreenState.OFFLINE) MgtikOfflineBanner()
        Text("خطوط Neighbor Discovery تثبت أن الجهاز أعلن عن نفسه ضمن نطاق الطبقة الثانية الذي استقبله الراوتر على الواجهة؛ لا تثبت وحدها وجود كابل مباشر. أجهزة Bridge Host تُعرض منفصلة كمواقع تعلّم MAC.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Legend()
        if (level2.isEmpty()) {
            SectionCard("لا توجد جيران مكتشفون على Layer 2") {
                Text("لم تُسجّل آخر قراءة أي إعلان Neighbor على واجهات الراوتر. هذا لا يعني عدم وجود أجهزة؛ قد تكون بروتوكولات MNDP أو CDP أو LLDP غير مفعّلة أو محجوبة على الواجهات المقابلة. لن نرسم روابط تخمينية.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        if (level2.isNotEmpty()) BoxWithConstraints(Modifier.fillMaxWidth()) {
            val w = maxWidth.value
            fun xs(n: Int, i: Int) = w * (i + 0.5f) / n
            fun nodeW(n: Int) = minOf(104f, w / n - 6f)

            val pos = HashMap<String, Pair<Float, Float>>()
            val width = HashMap<String, Float>()
            pos["router"] = xs(1, 0) to 0f; width["router"] = 120f
            ifaces.forEachIndexed { i, f -> pos["if_$f"] = xs(ifaces.size, i) to LEVEL_GAP; width["if_$f"] = nodeW(ifaces.size) }
            level2.forEachIndexed { i, d -> pos[d.id] = xs(level2.size, i) to LEVEL_GAP * 2; width[d.id] = nodeW(level2.size) }

            val edges = buildList {
                ifaces.forEach { f -> add(Edge(pos["router"]!!, pos["if_$f"]!!, true)) }
                level2.forEach { d -> add(Edge(pos["if_${d.iface}"]!!, pos[d.id]!!, d.linkAgeMin == 0)) }
            }
            val totalH = LEVEL_GAP * 2 + NODE_H

            val lineColor = MaterialTheme.colorScheme.outline
            val dashed = PathEffect.dashPathEffect(floatArrayOf(10f, 10f))
            Canvas(Modifier.fillMaxWidth().height(totalH.dp)) {
                edges.forEach { e ->
                    drawLine(
                        color = lineColor,
                        start = Offset(e.from.first.dp.toPx(), (e.from.second + NODE_H).dp.toPx()),
                        end = Offset(e.to.first.dp.toPx(), e.to.second.dp.toPx()),
                        strokeWidth = (if (e.confirmed) 2f else 1.5f).dp.toPx(),
                        pathEffect = if (e.confirmed) null else dashed
                    )
                }
            }
            // العقد فوق الخطوط
            PillNode("router", stringResource(R.string.nd_topo_router, router.displayName), pos["router"]!!, 120f, null)
            ifaces.forEach { f -> PillNode("if_$f", f, pos["if_$f"]!!, width["if_$f"]!!, null) }
            level2.forEach { d ->
                DeviceNode(d, pos[d.id]!!, width[d.id]!!) { onOpenDevice(d.id) }
            }
        }

        if (attached.isNotEmpty()) {
            SectionCard("أجهزة مرصودة خلف منافذ الجسر") {
                Text("هذه عناوين MAC تعلّمها جدول Bridge Host على المنفذ المذكور. قد تكون الأجهزة خلف سويتش أو نقطة وصول؛ لا تعني وصلة مباشرة.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                attached.groupBy { it.attachmentPort ?: "—" }.forEach { (port, rows) ->
                    Text(port, style = MaterialTheme.typography.titleSmall)
                    rows.forEach { d -> DeviceRow(d, { onOpenDevice(d.id) }) }
                }
            }
        }

        if (unlinked.isNotEmpty()) {
            SectionCard(stringResource(R.string.nd_topo_unlinked_title)) {
                Text(stringResource(R.string.nd_topo_unlinked_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                unlinked.forEach { d -> DeviceRow(d, { onOpenDevice(d.id) }) }
            }
        }
    }
}

@Composable
private fun Legend() {
    SectionCard(stringResource(R.string.nd_topo_legend)) {
        Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                Text("━━", color = MaterialTheme.colorScheme.outline)
                Text("جارٍ مُعلن ضمن نطاق Layer 2 عبر Neighbor Discovery", style = MaterialTheme.typography.bodySmall)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                Text("┄┄", color = MaterialTheme.colorScheme.outline)
                Text("علاقة من رصد سابق (قديمة)", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun PillNode(key: String, label: String, p: Pair<Float, Float>, w: Float, onClick: (() -> Unit)?) {
    Surface(
        modifier = Modifier.offset(x = (p.first - w / 2).dp, y = p.second.dp).width(w.dp).height(NODE_H.dp)
            .let { if (onClick != null) it.clickable(onClick = onClick) else it },
        shape = RoundedCornerShape(Dimens.RadiusPill), color = MaterialTheme.colorScheme.primaryContainer
    ) {
        Column(Modifier.padding(Dimens.SpaceXS), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onPrimaryContainer, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun DeviceNode(d: DeviceUi, p: Pair<Float, Float>, w: Float, onClick: () -> Unit) {
    Surface(
        modifier = Modifier.offset(x = (p.first - w / 2).dp, y = p.second.dp).width(w.dp).height(NODE_H.dp).clickable(onClick = onClick),
        shape = RoundedCornerShape(Dimens.RadiusMD), color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(Modifier.padding(Dimens.SpaceXS), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
                ConnDot(d.conn)
                Icon(d.kind.icon(), null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(d.displayName, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
            Text(listOfNotNull(d.linkDetail, d.remoteInterface?.let { "منفذ الجار: " + it }, d.linkAgeMin?.let { "آخر رصد: " + it + " د" }).joinToString(" · ").ifBlank { d.linkSource?.code ?: "دليل مباشر" }, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
