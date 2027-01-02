import re
M='app/src/main/java/ps/mgtik/hotspot/'
def rd(f): return open(M+f,encoding='utf-8',newline='').read()
def wr(f,s): open(M+f,'w',encoding='utf-8',newline='').write(s)
def sub(f,a,c,n=1):
    s=rd(f)
    if '\r\n' in s: a=a.replace('\n','\r\n'); c=c.replace('\n','\r\n')
    assert s.count(a)==n,(f,a,s.count(a)); wr(f,s.replace(a,c))
S58='ui/screens/S58_HotspotAllowedAppsScreen.kt'
sub(S58,'import ps.mgtik.hotspot.domain.hotspot.HotspotAllowedApps\n','import ps.mgtik.hotspot.R\nimport ps.mgtik.hotspot.domain.hotspot.HotspotAllowedApps\n')
sub('data/servicespackages/DeploymentController.kt','            uploadAttempted = true\n            runInterruptible(Dispatchers.IO) {\n                FtpClient(config.host, port).use { ftp ->','            runInterruptible(Dispatchers.IO) {\n                FtpClient(config.host, port).use { ftp ->')
U='data/userman/UserManModels.kt'
sub(U,'UmAuthenticationEvidence.NOT_TESTED\n) {','UmAuthenticationEvidence.NOT_TESTED,\n    val runtime: UmRadiusRuntimeStats = UmRadiusRuntimeStats()\n) {')
sub(U,'profilesAllUseRadius: Boolean\n        ) = UmRadiusDiagnostics(\n','profilesAllUseRadius: Boolean,\n            runtime: UmRadiusRuntimeStats = UmRadiusRuntimeStats()\n        ) = UmRadiusDiagnostics(\n            runtime = runtime,\n')
V='discovery/id/SnmpV3.kt'
sub(V,'OctetString(snmpSession.getMPv3().getLocalEngineID())','OctetString((snmpSession.messageDispatcher.getMessageProcessingModel(org.snmp4j.mp.MPv3.ID) as org.snmp4j.mp.MPv3).localEngineID)')
sub(V,'org.snmp4j.SnmpConstants.version3','org.snmp4j.mp.SnmpConstants.version3')
N='ui/navigation/MgtikNavGraph.kt'
s=rd(N); nl='\r\n' if '\r\n' in s else '\n'
m=re.search(r'([ \t]*onRouterShutdown = .*?\n[ \t]*onRouterReboot = .*?\n[ \t]*routerPowerBusy = .*?\n[ \t]*routerPowerMessage = .*?\n[ \t]*onRouterPowerMessageShown = .*?\n)',s); assert m
block=m[1]; s=s.replace(block,'')
k=s.index('S3_OverviewScreen(',s.index('val powerState by'))
a='state = mgtikState,'+nl; j=s.index(a,k)+len(a)
wr(N,s[:j]+block+s[j:])
B='ui/screens/BroadbandScreen.kt'
sub(B,'add = { adding = true }, go = { selected = it.name }, list = ::openList)','add = { adding = true }, go = { selected = it.name }, list = ::openList, onOpenPackages = onOpenPackages)')
sub(B,'add: () -> Unit, go: (Section) -> Unit, list: (ListFilter) -> Unit) {','add: () -> Unit, go: (Section) -> Unit, list: (ListFilter) -> Unit, onOpenPackages: () -> Unit) {')
s=rd(B); assert s.count('Notices(data, state)')==2
wr(B,s.replace('private fun Notices(data: BroadbandData, state: BroadbandState)','private fun Notices(data: BroadbandData, state: BroadbandState, onOpenPackages: () -> Unit)').replace('                Notices(data, state)','                Notices(data, state, onOpenPackages)').replace('        Notices(data, state)\r\n' if '\r\n' in s else '        Notices(data, state)\n','        Notices(data, state, onOpenPackages)'+('\r\n' if '\r\n' in s else '\n')))
P='ui/screens/S50_ServicesPackagesScreen.kt'
sub(P,'busy, viewModel, onOpenCenter)','busy, viewModel, onOpenCenter) { name, action -> pendingPackageAction = name to action }')
sub(P,'vm: ServicesPackagesViewModel, onOpenCenter: (String) -> Unit) {','vm: ServicesPackagesViewModel, onOpenCenter: (String) -> Unit, onAction: (String, PackageAction) -> Unit) {')
for a in ('ENABLE','DISABLE','UNINSTALL'):
    sub(P,f'pendingPackageAction = p.name to PackageAction.{a}',f'onAction(p.name, PackageAction.{a})')
D='ui/screens/discovery/DiscoveryUiModels.kt'
sub(D,'enum class VendorVerify(','''/** علاقة طوبولوجيا مبنية على دليل من الراوتر، مع درجة ثقتها وشرحها. */
data class TopologyEvidenceUi(
    val layer: String,
    val source: Proto,
    val confidence: Double,
    val localPort: String?,
    val remotePort: String?,
    val explanation: String
)

enum class VendorVerify(''')
sub('ui/screens/discovery/TopologyScreen.kt','unlinked.forEach { DeviceRow(it) { onOpenDevice(it.id) } }','unlinked.forEach { DeviceRow(it, { onOpenDevice(it.id) }) }')
