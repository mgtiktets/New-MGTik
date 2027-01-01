package ps.mgtik.hotspot.ui.screens.discovery

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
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

/** مختبر الاختبار الميداني: نتائج حقيقية من الراوتر المتصل. بلا بيانات تجريبية. */
@Composable
fun DiscoveryLabScreen(modifier: Modifier = Modifier, vm: DiscoveryLabViewModel = hiltViewModel()) {
    val st by vm.state.collectAsState()
    var community by rememberSaveable { mutableStateOf("") }
    var truth by rememberSaveable { mutableStateOf("") }
    var external by rememberSaveable { mutableStateOf(false) }
    val ctx = LocalContext.current
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Dimens.ScreenHorizontalPadding), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
        Text("اختبار ميداني على الراوتر المتصل حالياً. يقرأ ARP وDHCP وBridge Host وNeighbor، ثم يحاول التعرف على كل جهاز، ويعرض نتيجة منفصلة لكل جهاز.", style = MaterialTheme.typography.bodySmall)
        Text(st.ouiLine ?: "…", style = MaterialTheme.typography.labelMedium)
        OutlinedButton(onClick = vm::updateOui, enabled = !st.updating, modifier = Modifier.fillMaxWidth()) { Text(if (st.updating) "جارٍ تحديث قاعدة IEEE…" else "تحديث قاعدة IEEE من الإنترنت") }
        st.message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        OutlinedTextField(community, { community = it }, singleLine = true, label = { Text("SNMP community (اختياري، مصرَّح بها فقط)") }, modifier = Modifier.fillMaxWidth())
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
            Switch(external, { external = it }); Text("بحث خارجي (يرسل أول 6 خانات OUI فقط)", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        }
        OutlinedTextField(truth, { truth = it }, minLines = 3, label = { Text("الحقيقة المعروفة (اختياري): MAC=الشركة|الموديل|النوع|الوصف — سطر لكل جهاز") }, modifier = Modifier.fillMaxWidth())
        Button(onClick = { vm.run(community, truth, external) }, enabled = !st.running, modifier = Modifier.fillMaxWidth()) { Text(if (st.running) "جارٍ الاختبار…" else "ابدأ الاختبار الميداني") }
        st.report?.let { r ->
            OutlinedButton(onClick = {
                ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, r), null))
            }, modifier = Modifier.fillMaxWidth()) { Text("مشاركة التقرير") }
            SelectionContainer { Text(r, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
        }
    }
}
