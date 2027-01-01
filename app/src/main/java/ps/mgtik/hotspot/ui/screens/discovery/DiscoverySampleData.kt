package ps.mgtik.hotspot.ui.screens.discovery

/**
 * بيانات تجريبية للتصميم فقط (المرحلة 1). تغطي كل حالات الهوية: مؤكد/جزئي/مرجّح/مجهول/فشل/مراجعة،
 * MAC عشوائي، شركة بلا موديل، تضارب أدلة، جهاز اختفى، جهاز جديد. تُستبدل بمصدر Room في المرحلة 2.
 * العناوين المستعملة وهمية ولا تمثل تخصيصات IEEE حقيقية.
 */
object DiscoverySampleData {
    val interfaces = listOf("bridge-lan", "ether2", "wlan1")

    private fun ev(p: Proto, f: EvField, v: String?, s: EvStatus, age: Int? = 5) = Evidence(p, f, v, s, age)
    private fun at(p: Proto, o: Outcome, d: String?, age: Int = 4) = ProbeAttempt(p, o, d, age)

    val devices: List<DeviceUi> = listOf(
        DeviceUi(
            id = "d1", name = "hEX S (Gateway)", ip = "192.168.88.1", mac = "48:8F:5A:3C:11:20", macKind = MacKind.GLOBAL,
            hostname = "MikroTik", iface = "bridge-lan", vendorRegistered = "Routerboard.com", vendorActual = "MikroTik",
            model = "RB760iGS (hEX S)", kind = Kind.ROUTER, vendorConf = Conf.CONFIRMED, modelConf = Conf.CONFIRMED,
            kindConf = Conf.CONFIRMED, conn = ConnState.ONLINE, ident = IdentState.IDENTIFIED, firstSeenMin = 90 * 1440, lastSeenMin = 0,
            reasons = listOf(Reason.VENDOR_REGISTERED), manageable = true,
            evidence = listOf(
                ev(Proto.OUI, EvField.VENDOR, "Routerboard.com", EvStatus.CONFIRMED),
                ev(Proto.NEIGHBOR, EvField.MODEL, "RB760iGS", EvStatus.CONFIRMED),
                ev(Proto.NEIGHBOR, EvField.HOSTNAME, "MikroTik", EvStatus.CONFIRMED)
            ),
            attempts = listOf(at(Proto.NEIGHBOR, Outcome.SUCCESS, "identity + board-name"))
        ),
        DeviceUi(
            id = "d2", name = null, ip = "192.168.88.10", mac = "08:10:76:A1:44:9C", macKind = MacKind.GLOBAL,
            hostname = null, iface = "bridge-lan", vendorRegistered = "Netis Systems", vendorActual = "Netis Systems",
            model = null, kind = Kind.ACCESS_POINT, vendorConf = Conf.HIGH, modelConf = Conf.NONE, kindConf = Conf.MEDIUM,
            conn = ConnState.ONLINE, ident = IdentState.PARTIAL, firstSeenMin = 40 * 1440, lastSeenMin = 1,
            reasons = listOf(Reason.VENDOR_REGISTERED, Reason.HTTP_FAMILY, Reason.SERVICES_MATCH_AP),
            missing = listOf(Reason.NO_HOSTNAME, Reason.NO_DIRECT_MODEL, Reason.SNMP_SILENT, Reason.SSDP_SILENT),
            next = NextStep.OPEN_ADMIN, manageable = true, parentId = "d1", linkSource = Proto.BRIDGE_HOST,
            evidence = listOf(
                ev(Proto.OUI, EvField.VENDOR, "Netis Systems", EvStatus.CONFIRMED),
                ev(Proto.HTTP, EvField.KIND, "Netis-family admin page", EvStatus.INFERRED),
                ev(Proto.DHCP, EvField.KIND, "network-gear lease pattern", EvStatus.INFERRED),
                ev(Proto.SNMP, EvField.MODEL, null, EvStatus.UNAVAILABLE, null),
                ev(Proto.SSDP, EvField.MODEL, null, EvStatus.UNAVAILABLE, null)
            ),
            attempts = listOf(
                at(Proto.OUI, Outcome.SUCCESS, "MA-L match"),
                at(Proto.HTTP, Outcome.SUCCESS, "HTTP 200, login page, no model string"),
                at(Proto.SNMP, Outcome.TIMEOUT, "UDP 161 · 3s"),
                at(Proto.SSDP, Outcome.NOT_SUPPORTED, "no M-SEARCH reply")
            ),
            history = listOf(HistoryEvent(HistoryKind.FIRST_SEEN, null, "192.168.88.10", 40 * 1440))
        ),
        DeviceUi(
            id = "d3", name = "Pepspot-Lobby", ip = "192.168.88.11", mac = "C4:AD:34:0B:7E:51", macKind = MacKind.GLOBAL,
            hostname = "pepspot", iface = "ether2", vendorRegistered = "Routerboard.com", vendorActual = "MikroTik",
            model = "cAP lite", kind = Kind.ACCESS_POINT, vendorConf = Conf.CONFIRMED, modelConf = Conf.HIGH, kindConf = Conf.HIGH,
            conn = ConnState.ONLINE, ident = IdentState.IDENTIFIED, firstSeenMin = 60 * 1440, lastSeenMin = 0,
            reasons = listOf(Reason.LLDP_DIRECT, Reason.VENDOR_REGISTERED), manageable = true, parentId = "d1", linkSource = Proto.NEIGHBOR,
            evidence = listOf(
                ev(Proto.LLDP_CDP, EvField.MODEL, "cAP lite", EvStatus.CONFIRMED),
                ev(Proto.OUI, EvField.VENDOR, "Routerboard.com", EvStatus.CONFIRMED)
            ),
            attempts = listOf(at(Proto.NEIGHBOR, Outcome.SUCCESS, "MNDP/LLDP advertised"))
        ),
        DeviceUi(
            id = "d4", name = null, ip = "192.168.88.34", mac = "9A:2F:5C:71:0D:E8", macKind = MacKind.LOCAL_RANDOM,
            hostname = null, iface = "wlan1", vendorRegistered = null, vendorActual = null, model = null,
            kind = Kind.SMARTPHONE, vendorConf = Conf.NONE, modelConf = Conf.NONE, kindConf = Conf.LOW,
            conn = ConnState.ONLINE, ident = IdentState.PROBABLE, firstSeenMin = 12, lastSeenMin = 0, isNew = true,
            reasons = listOf(Reason.RANDOM_MAC, Reason.MDNS_MATCH_PHONE),
            missing = listOf(Reason.NO_HOSTNAME, Reason.NO_DIRECT_MODEL), next = NextStep.MANUAL_CLASSIFY,
            suggestion = Suggestion(Kind.SMARTPHONE, null, null),
            evidence = listOf(
                ev(Proto.OUI, EvField.VENDOR, null, EvStatus.UNAVAILABLE, null),
                ev(Proto.MDNS, EvField.SERVICES, "_companion-link._tcp", EvStatus.INFERRED, 2)
            ),
            attempts = listOf(
                at(Proto.OUI, Outcome.SKIPPED, "locally administered bit set"),
                at(Proto.MDNS, Outcome.SUCCESS, "service announced, no name"),
                at(Proto.HTTP, Outcome.BLOCKED, "connection refused :80/:443")
            ),
            history = listOf(HistoryEvent(HistoryKind.FIRST_SEEN, null, "192.168.88.34", 12))
        ),
        DeviceUi(
            id = "d5", name = "Android-Samir", ip = "192.168.88.52", mac = "F0:25:B7:19:C2:04", macKind = MacKind.GLOBAL,
            hostname = "Galaxy-A14", iface = "wlan1", vendorRegistered = "Samsung Electronics", vendorActual = "Samsung Electronics",
            model = "Galaxy A14", kind = Kind.SMARTPHONE, vendorConf = Conf.CONFIRMED, modelConf = Conf.MEDIUM, kindConf = Conf.HIGH,
            conn = ConnState.ONLINE, ident = IdentState.IDENTIFIED, firstSeenMin = 20 * 1440, lastSeenMin = 3,
            reasons = listOf(Reason.VENDOR_REGISTERED, Reason.MDNS_MATCH_PHONE),
            evidence = listOf(
                ev(Proto.DHCP, EvField.HOSTNAME, "Galaxy-A14", EvStatus.CONFIRMED),
                ev(Proto.OUI, EvField.VENDOR, "Samsung Electronics", EvStatus.CONFIRMED)
            ),
            attempts = listOf(at(Proto.DHCP, Outcome.SUCCESS, "hostname from lease"), at(Proto.SNMP, Outcome.NOT_SUPPORTED, null))
        ),
        DeviceUi(
            id = "d6", name = null, ip = "192.168.88.77", mac = "00:1B:63:84:2A:F0", macKind = MacKind.GLOBAL,
            hostname = "DESKTOP-4KQ2L", iface = "bridge-lan", vendorRegistered = "Apple, Inc.", vendorActual = "Apple, Inc.",
            model = null, kind = Kind.COMPUTER, vendorConf = Conf.HIGH, modelConf = Conf.NONE, kindConf = Conf.MEDIUM,
            conn = ConnState.ONLINE, ident = IdentState.NEEDS_REVIEW, firstSeenMin = 5 * 1440, lastSeenMin = 2,
            reasons = listOf(Reason.VENDOR_REGISTERED, Reason.CONFLICT_VENDOR_FP), next = NextStep.REVIEW_CONFLICT,
            suggestion = Suggestion(Kind.COMPUTER, "Apple, Inc.", null),
            evidence = listOf(
                ev(Proto.OUI, EvField.VENDOR, "Apple, Inc.", EvStatus.CONFIRMED),
                ev(Proto.DHCP, EvField.HOSTNAME, "DESKTOP-4KQ2L", EvStatus.CONFLICT, 2),
                ev(Proto.DHCP, EvField.KIND, "Windows-style client", EvStatus.CONFLICT, 2)
            ),
            attempts = listOf(at(Proto.DHCP, Outcome.SUCCESS, "Windows-style hostname vs Apple OUI"), at(Proto.SNMP, Outcome.NOT_SUPPORTED, null)),
            history = listOf(HistoryEvent(HistoryKind.IDENTITY_CHANGED, "Apple, Inc.", "Apple, Inc. / Windows-style", 120))
        ),
        DeviceUi(
            id = "d7", name = "كاميرا المدخل", ip = "192.168.88.90", mac = "BC:32:5F:AA:19:03", macKind = MacKind.GLOBAL,
            hostname = null, iface = "ether2", vendorRegistered = "Zhejiang Dahua Technology", vendorActual = "Dahua",
            model = null, kind = Kind.CAMERA, vendorConf = Conf.HIGH, modelConf = Conf.NONE, kindConf = Conf.MEDIUM,
            conn = ConnState.ONLINE, ident = IdentState.PARTIAL, firstSeenMin = 30 * 1440, lastSeenMin = 1,
            reasons = listOf(Reason.VENDOR_REGISTERED, Reason.HTTP_FAMILY), missing = listOf(Reason.NO_DIRECT_MODEL, Reason.HTTP_LOGIN_ONLY),
            next = NextStep.OPEN_ADMIN, manageable = true,
            evidence = listOf(ev(Proto.OUI, EvField.VENDOR, "Zhejiang Dahua Technology", EvStatus.CONFIRMED), ev(Proto.HTTP, EvField.KIND, "IP-camera web UI", EvStatus.INFERRED)),
            attempts = listOf(at(Proto.HTTP, Outcome.AUTH_REJECTED, "401 — لم تُحاوَل بيانات دخول"), at(Proto.SSDP, Outcome.TIMEOUT, "M-SEARCH · 3s"))
        ),
        DeviceUi(
            id = "d8", name = null, ip = "192.168.88.101", mac = "00:04:A3:55:6B:12", macKind = MacKind.GLOBAL,
            hostname = "VTech-Phone", iface = "bridge-lan", vendorRegistered = "VTech Telecommunications", vendorActual = "VTech",
            model = null, kind = Kind.IOT, vendorConf = Conf.HIGH, modelConf = Conf.NONE, kindConf = Conf.LOW,
            conn = ConnState.ONLINE, ident = IdentState.PROBABLE, firstSeenMin = 70 * 1440, lastSeenMin = 6,
            reasons = listOf(Reason.VENDOR_REGISTERED, Reason.VENDOR_ONLY), missing = listOf(Reason.NO_DIRECT_MODEL), next = NextStep.MANUAL_CLASSIFY,
            suggestion = Suggestion(Kind.IOT, "VTech", null),
            evidence = listOf(ev(Proto.OUI, EvField.VENDOR, "VTech Telecommunications", EvStatus.CONFIRMED), ev(Proto.DHCP, EvField.HOSTNAME, "VTech-Phone", EvStatus.CONFIRMED)),
            attempts = listOf(at(Proto.SSDP, Outcome.NOT_SUPPORTED, null), at(Proto.HTTP, Outcome.BLOCKED, "no open web port"))
        ),
        DeviceUi(
            id = "d9", name = null, ip = "192.168.88.120", mac = "E8:94:F6:2D:90:7A", macKind = MacKind.GLOBAL,
            hostname = null, iface = "bridge-lan", vendorRegistered = "TP-Link Technologies", vendorActual = "TP-Link",
            model = null, kind = Kind.UNKNOWN, vendorConf = Conf.HIGH, modelConf = Conf.NONE, kindConf = Conf.NONE,
            conn = ConnState.ONLINE, ident = IdentState.UNKNOWN, firstSeenMin = 2 * 1440, lastSeenMin = 4,
            reasons = listOf(Reason.VENDOR_ONLY), missing = listOf(Reason.NO_HOSTNAME, Reason.SNMP_SILENT, Reason.SSDP_SILENT, Reason.NO_DIRECT_MODEL),
            next = NextStep.RETRY_LATER,
            evidence = listOf(ev(Proto.OUI, EvField.VENDOR, "TP-Link Technologies", EvStatus.CONFIRMED)),
            attempts = listOf(at(Proto.SNMP, Outcome.TIMEOUT, "UDP 161 · 3s"), at(Proto.SSDP, Outcome.TIMEOUT, "M-SEARCH · 3s"), at(Proto.HTTP, Outcome.BLOCKED, "no response :80"))
        ),
        DeviceUi(
            id = "d10", name = null, ip = "192.168.88.133", mac = "DA:11:40:9E:03:6B", macKind = MacKind.LOCAL_RANDOM,
            hostname = null, iface = "wlan1", vendorRegistered = null, vendorActual = null, model = null, kind = Kind.UNKNOWN,
            vendorConf = Conf.NONE, modelConf = Conf.NONE, kindConf = Conf.NONE, conn = ConnState.ONLINE, ident = IdentState.FAILED,
            firstSeenMin = 3, lastSeenMin = 0, isNew = true,
            reasons = listOf(Reason.ALL_FAILED, Reason.RANDOM_MAC), missing = listOf(Reason.NO_HOSTNAME, Reason.NO_DIRECT_MODEL),
            next = NextStep.MANUAL_CLASSIFY,
            attempts = listOf(at(Proto.OUI, Outcome.SKIPPED, "locally administered"), at(Proto.MDNS, Outcome.TIMEOUT, "no announcements"), at(Proto.SSDP, Outcome.TIMEOUT, null), at(Proto.HTTP, Outcome.BLOCKED, null)),
            evidence = emptyList()
        ),
        DeviceUi(
            id = "d11", name = "طابعة المكتب", ip = "192.168.88.140", mac = "3C:2A:F4:10:8B:C9", macKind = MacKind.GLOBAL,
            hostname = "BRN3C2AF4108BC9", iface = "bridge-lan", vendorRegistered = "Brother Industries", vendorActual = "Brother",
            model = "MFC (series)", kind = Kind.PRINTER, vendorConf = Conf.CONFIRMED, modelConf = Conf.LOW, kindConf = Conf.HIGH,
            conn = ConnState.OFFLINE, ident = IdentState.PARTIAL, firstSeenMin = 80 * 1440, lastSeenMin = 9 * 60,
            reasons = listOf(Reason.VENDOR_REGISTERED, Reason.MDNS_MATCH_PHONE), missing = listOf(Reason.NO_DIRECT_MODEL), next = NextStep.OPEN_ADMIN,
            evidence = listOf(ev(Proto.MDNS, EvField.SERVICES, "_ipp._tcp, _printer._tcp", EvStatus.CONFIRMED, 540), ev(Proto.DHCP, EvField.HOSTNAME, "BRN3C2AF4108BC9", EvStatus.CONFIRMED, 540)),
            attempts = listOf(at(Proto.MDNS, Outcome.SUCCESS, "_ipp._tcp", 540))
        ),
        DeviceUi(
            id = "d12", name = null, ip = "192.168.88.160", mac = "70:4F:57:6A:21:B5", macKind = MacKind.GLOBAL,
            hostname = "tapo-plug", iface = "wlan1", vendorRegistered = "TP-Link Systems", vendorActual = "TP-Link",
            model = "Smart Plug", kind = Kind.IOT, vendorConf = Conf.HIGH, modelConf = Conf.LOW, kindConf = Conf.MEDIUM,
            conn = ConnState.DISAPPEARED, ident = IdentState.PROBABLE, firstSeenMin = 15 * 1440, lastSeenMin = 3 * 1440,
            reasons = listOf(Reason.VENDOR_REGISTERED), missing = listOf(Reason.NO_DIRECT_MODEL), next = NextStep.RETRY_LATER,
            evidence = listOf(ev(Proto.DHCP, EvField.HOSTNAME, "tapo-plug", EvStatus.CONFIRMED, 4320)),
            history = listOf(HistoryEvent(HistoryKind.DISAPPEARED, "192.168.88.160", null, 3 * 1440), HistoryEvent(HistoryKind.IP_CHANGED, "192.168.88.151", "192.168.88.160", 6 * 1440))
        ),
        DeviceUi(
            id = "d13", name = "SW-Back", ip = "192.168.88.5", mac = "74:4D:28:90:3E:AA", macKind = MacKind.GLOBAL,
            hostname = "CRS109", iface = "ether2", vendorRegistered = "Routerboard.com", vendorActual = "MikroTik", model = "CRS109-8G-1S-2HnD",
            kind = Kind.SWITCH, vendorConf = Conf.CONFIRMED, modelConf = Conf.CONFIRMED, kindConf = Conf.CONFIRMED,
            conn = ConnState.ONLINE, ident = IdentState.IDENTIFIED, firstSeenMin = 80 * 1440, lastSeenMin = 0, manageable = true,
            parentId = "d1", linkSource = Proto.NEIGHBOR, reasons = listOf(Reason.LLDP_DIRECT),
            evidence = listOf(ev(Proto.NEIGHBOR, EvField.MODEL, "CRS109-8G-1S-2HnD", EvStatus.CONFIRMED)),
            attempts = listOf(at(Proto.NEIGHBOR, Outcome.SUCCESS, "MNDP"))
        ),
        DeviceUi(
            id = "d14", name = "PC-Accounting", ip = "192.168.88.61", mac = "B0:7B:25:42:9D:10", macKind = MacKind.GLOBAL,
            hostname = "ACC-PC", iface = "ether2", vendorRegistered = "Dell Inc.", vendorActual = "Dell", model = null,
            kind = Kind.COMPUTER, vendorConf = Conf.HIGH, modelConf = Conf.NONE, kindConf = Conf.MEDIUM,
            conn = ConnState.ONLINE, ident = IdentState.PARTIAL, firstSeenMin = 50 * 1440, lastSeenMin = 1,
            parentId = "d13", linkSource = Proto.BRIDGE_HOST, reasons = listOf(Reason.VENDOR_REGISTERED), missing = listOf(Reason.NO_DIRECT_MODEL),
            evidence = listOf(ev(Proto.DHCP, EvField.HOSTNAME, "ACC-PC", EvStatus.CONFIRMED)),
            attempts = listOf(at(Proto.SNMP, Outcome.NOT_SUPPORTED, null))
        ),
        DeviceUi(
            id = "d15", name = null, ip = "192.168.88.71", mac = "AC:84:C6:11:F0:2E", macKind = MacKind.GLOBAL,
            hostname = null, iface = "wlan1", vendorRegistered = "TP-Link Technologies", vendorActual = "TP-Link", model = null,
            kind = Kind.REPEATER, vendorConf = Conf.HIGH, modelConf = Conf.NONE, kindConf = Conf.LOW,
            conn = ConnState.ONLINE, ident = IdentState.PROBABLE, firstSeenMin = 9 * 1440, lastSeenMin = 2,
            parentId = "d3", linkSource = null, reasons = listOf(Reason.VENDOR_REGISTERED), missing = listOf(Reason.NO_DIRECT_MODEL), next = NextStep.OPEN_ADMIN,
            suggestion = Suggestion(Kind.REPEATER, "TP-Link", null),
            evidence = listOf(ev(Proto.OUI, EvField.VENDOR, "TP-Link Technologies", EvStatus.CONFIRMED))
        )
    )

    val vendors: List<VendorRecord> = listOf(
        VendorRecord("08:10:76:A1:44:9C", "08:10:76", "MA-L", "Netis Systems", "Netis Systems", "IEEE MA-L", "2026-12-01", VendorVerify.VERIFIED, MacKind.GLOBAL),
        VendorRecord("C4:AD:34:0B:7E:51", "C4:AD:34", "MA-L", "Routerboard.com", "MikroTik", "IEEE MA-L", "2026-12-01", VendorVerify.VERIFIED, MacKind.GLOBAL),
        VendorRecord("E8:94:F6:2D:90:7A", "E8:94:F6", "MA-L", "TP-Link Technologies", "TP-Link", "IEEE MA-L", "2026-12-01", VendorVerify.VERIFIED, MacKind.GLOBAL),
        VendorRecord("BC:32:5F:AA:19:03", "BC:32:5F", "MA-M", "Zhejiang Dahua Technology", "Dahua", "IEEE MA-M", "2026-12-01", VendorVerify.VERIFIED, MacKind.GLOBAL),
        VendorRecord("00:1B:63:84:2A:F0", "00:1B:63", "MA-L", "Apple, Inc.", null, "IEEE MA-L", "2026-12-01", VendorVerify.VERIFIED, MacKind.GLOBAL),
        VendorRecord("5C:12:AB:00:7D:41", "5C:12:AB", "MA-S", "Shenzhen ODM Modules Ltd", "Netis Systems", "Web lookup (cached)", "2026-12-18", VendorVerify.CACHED_EXTERNAL, MacKind.GLOBAL),
        VendorRecord("9A:2F:5C:71:0D:E8", "—", "—", null, null, "—", "—", VendorVerify.NOT_ALLOCATED, MacKind.LOCAL_RANDOM)
    )
}
