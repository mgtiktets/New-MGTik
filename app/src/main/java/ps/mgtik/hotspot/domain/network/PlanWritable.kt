package ps.mgtik.hotspot.domain.network

import ps.mgtik.hotspot.domain.network.NetworkPlans.DNS_STATIC
import ps.mgtik.hotspot.domain.network.NetworkPlans.FILTER
import ps.mgtik.hotspot.domain.network.NetworkPlans.NAT
import ps.mgtik.hotspot.domain.network.NetworkServices as NS

/** حقول كل مسار القابلة لإعادة الإرسال عند التراجع. */
internal object PlanWritable {
    private fun fields(list: String) = list.split(' ').toSet() + "comment"

    /** الحقول القابلة للكتابة لكل مسار (اتحاد v6 وv7)؛ ما عداها للقراءة فقط ولا يُعاد إرساله. */
    val WRITABLE = mapOf(
        NS.PPPOE to fields("service-name interface max-mtu max-mru mrru authentication keepalive-timeout one-session-per-host " +
            "max-sessions default-profile pado-delay disabled accept-empty-service pppoe-over-vlan-range"),
        NS.HOTSPOT to fields("name interface address-pool profile idle-timeout keepalive-timeout login-timeout addresses-per-mac disabled"),
        NS.DHCP to fields("name interface relay address-pool lease-time bootp-support bootp-lease-time authoritative disabled src-address " +
            "add-arp always-broadcast use-radius lease-script delay-threshold conflict-detection insert-queue-before parent-queue " +
            "use-framed-as-classless dhcp-option-set server-address client-mac-limit allow-dual-stack-queue address-lists support-broadband-tr101"),
        NS.RADIUS to fields("service called-id domain address secret authentication-port accounting-port timeout accounting-backup realm " +
            "protocol certificate src-address disabled require-message-auth"),
        NS.PPP_PROFILE to fields("name local-address remote-address remote-ipv6-prefix-pool dhcpv6-pd-pool dhcpv6-lease-time bridge " +
            "bridge-horizon bridge-learning bridge-path-cost bridge-port-priority bridge-port-vid bridge-port-trusted incoming-filter " +
            "outgoing-filter address-list interface-list dns-server wins-server use-compression use-encryption only-one change-tcp-mss " +
            "use-upnp use-ipv6 use-mpls session-timeout idle-timeout rate-limit parent-queue queue-type insert-queue-before on-up on-down"),
        NS.HOTSPOT_PROFILE to fields("name hotspot-address dns-name html-directory html-directory-override http-proxy smtp-server login-by " +
            "http-cookie-lifetime split-user-domain use-radius radius-accounting radius-interim-update nas-port-type rate-limit " +
            "radius-default-domain radius-location-id radius-location-name radius-mac-format mac-auth-mode mac-auth-password " +
            "trial-uptime-limit trial-uptime-reset trial-user-profile https-redirect ssl-certificate install-hotspot-queue"),
        NS.POOL to fields("name ranges next-pool"),
        NS.DHCP_NETWORK to fields("address gateway netmask dns-server wins-server ntp-server domain dhcp-option dhcp-option-set " +
            "boot-file-name next-server caps-manager dns-none"),
        NS.ADDRESS to fields("address network interface disabled"),
        NAT to fields("chain action src-address out-interface disabled"),
        FILTER to fields("chain action protocol dst-port in-interface disabled"),
        NS.DHCP_LEASE to fields("address mac-address client-id server lease-time block-access rate-limit address-lists " +
            "always-broadcast use-src-mac dhcp-option dhcp-option-set insert-queue-before parent-queue queue-type disabled"),
        DNS_STATIC to fields("name regexp address ttl disabled type cname forward-to mx-exchange mx-preference srv-target srv-port " +
            "srv-priority srv-weight ns text match-subdomain address-list")
    )
}
