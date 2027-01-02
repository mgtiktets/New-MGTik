package ps.mgtik.hotspot.ui.screens.discovery

import android.content.Intent
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import ps.mgtik.hotspot.ui.designsystem.MgtikButton
import ps.mgtik.hotspot.ui.designsystem.MgtikButtonStyle
import ps.mgtik.hotspot.ui.designsystem.MgtikTextField
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.viewmodel.DiscoveryLabViewModel
import ps.mgtik.hotspot.discovery.simulation.EnvironmentFault
import ps.mgtik.hotspot.discovery.simulation.EnvironmentScale

/** مختبر الاختبار الميداني: نتائج حقيقية من الراوتر المتصل. بلا بيانات تجريبية. */
@Composable
fun DiscoveryLabScreen(modifier: Modifier = Modifier, vm: DiscoveryLabViewModel = hiltViewModel()) {
    val st by vm.state.collectAsState()
    var community by rememberSaveable { mutableStateOf("") }
    var truth by rememberSaveable { mutableStateOf("") }
    var external by rememberSaveable { mutableStateOf(false) }
    var scale by rememberSaveable { mutableStateOf(EnvironmentScale.MEDIUM) }
    var fault by rememberSaveable { mutableStateOf(EnvironmentFault.NONE) }
    val ctx = LocalContext.current
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Dimens.ScreenHorizontalPadding), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
        Text("اختبار ميداني على الراوتر المتصل حالياً. يقرأ ARP وDHCP وBridge Host وNeighbor، ثم يحاول التعرف على كل جهاز، ويعرض نتيجة منفصلة لكل جهاز.", style = MaterialTheme.typography.bodySmall)
        Text(st.ouiLine ?: "…", style = MaterialTheme.typography.labelMedium)
        MgtikButton(text = if (st.updating) "جارٍ تحديث قاعدة IEEE…" else "تحديث قاعدة IEEE من الإنترنت", onClick = vm::updateOui, enabled = !st.updating, modifier = Modifier.fillMaxWidth(), style = MgtikButtonStyle.Secondary, loading = st.updating)
        st.message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        MgtikTextField(community, { community = it }, "SNMP community (اختياري، مصرَّح بها فقط)")
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
            Switch(external, { external = it }); Text("بحث خارجي (يرسل أول 6 خانات OUI فقط)", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        }
        MgtikTextField(truth, { truth = it }, "الحقيقة المعروفة (اختياري): MAC=الشركة|الموديل|النوع|الوصف — سطر لكل جهاز", singleLine = false, minLines = 3)
        MgtikButton(text = if (st.running) "جارٍ الاختبار…" else "ابدأ الاختبار الميداني", onClick = { vm.run(community, truth, external) }, enabled = !st.running, modifier = Modifier.fillMaxWidth(), loading = st.running)
        Text("محاكاة بيئات الشبكات", style = MaterialTheme.typography.titleMedium)
        Text("بيانات اصطناعية معزولة تمر عبر محرك دمج سجلات الاكتشاف نفسه، ولا تُرسل إلى الراوتر ولا تُحفظ في سجل الأجهزة.", style = MaterialTheme.typography.bodySmall)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            EnvironmentScale.entries.forEach { item ->
                FilterChip(selected = scale == item, onClick = { scale = item }, label = { Text(when (item) {
                    EnvironmentScale.SMALL -> "صغيرة"
                    EnvironmentScale.MEDIUM -> "متوسطة"
                    EnvironmentScale.LARGE -> "كبيرة"
                }) })
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            EnvironmentFault.entries.forEach { item ->
                FilterChip(selected = fault == item, onClick = { fault = item }, label = { Text(when (item) {
                    EnvironmentFault.NONE -> "طبيعية"
                    EnvironmentFault.ARP_UNAVAILABLE -> "فشل ARP"
                    EnvironmentFault.DHCP_UNAVAILABLE -> "فشل DHCP"
                    EnvironmentFault.BRIDGE_UNAVAILABLE -> "فشل Bridge"
                    EnvironmentFault.NEIGHBOR_UNAVAILABLE -> "فشل Neighbor"
                    EnvironmentFault.IP_CONFLICT -> "تعارض IP"
                    EnvironmentFault.PARTIAL_OBSERVABILITY -> "رصد جزئي"
                }) })
            }
        }
        MgtikButton(text = "تشغيل المحاكاة", onClick = { vm.simulate(scale, fault) }, modifier = Modifier.fillMaxWidth(), style = MgtikButtonStyle.Secondary)
        st.simulationReport?.let { report ->
            SelectionContainer { Text(report, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
        }
        st.report?.let { r ->
            MgtikButton(text = "مشاركة التقرير", style = MgtikButtonStyle.Secondary, onClick = {
                ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, r), null))
            }, modifier = Modifier.fillMaxWidth())
            SelectionContainer { Text(r, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
        }
    }
}
