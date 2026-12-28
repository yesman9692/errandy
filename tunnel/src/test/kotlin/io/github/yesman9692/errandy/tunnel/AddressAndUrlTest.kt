package io.github.yesman9692.errandy.tunnel

import io.github.yesman9692.errandy.contracts.BindCandidate
import io.github.yesman9692.errandy.contracts.ChannelKind
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

private fun itf(name: String, vararg ips: String, up: Boolean = true, loopback: Boolean = false) =
    NetIf(name, up, loopback, ips.map { InetAddress.getByName(it) })

/** V-FR-002·V-AC-070: 주소 후보 고르기. */
class BindAddressesTest {
    @Test fun wifiAndVpnAreToldApart() {
        val got = BindAddresses.candidates(
            listOf(itf("tun0", "100.101.102.103"), itf("swlan0", "192.168.43.1"), itf("wlan0", "192.168.0.10", "fe80::1")),
        )
        assertEquals(
            listOf(
                BindCandidate(ChannelKind.WIFI, "192.168.0.10", "wlan0"),
                BindCandidate(ChannelKind.WIFI, "192.168.43.1", "swlan0"),
                BindCandidate(ChannelKind.VPN, "100.101.102.103", "tun0"),
            ),
            got,
        )
    }

    @Test fun cellularClatLoopbackDownAndOddAddressesAreNotOffered() {
        val got = BindAddresses.candidates(
            listOf(
                itf("lo", "127.0.0.1", loopback = true),
                itf("rmnet_data0", "10.20.30.40"),
                itf("ccmni1", "10.0.0.2"),
                itf("v4-wlan0", "192.0.0.4"),
                itf("p2p-wlan0-0", "192.168.49.1"),
                itf("dummy0", "10.1.1.1"),
                itf("ipsec3", "10.2.2.2"),
                itf("wlan0", "169.254.3.4", "0.0.0.0", "192.0.0.4"),
                itf("wlan1", "192.168.1.2", up = false),
            ),
        )
        assertEquals(emptyList(), got)
    }

    @Test fun publicAddressesAreNotOfferedOnWifiOrVpn() {
        val got = BindAddresses.candidates(
            listOf(itf("wlan0", "8.8.8.8"), itf("ppp0", "8.8.4.4"), itf("eth0", "172.20.1.5"), itf("wg0", "10.8.0.2", "1.1.1.1")),
        )
        assertEquals(listOf("172.20.1.5", "10.8.0.2"), got.map { it.address })
    }

    @Test fun anyAddressIsNeverACandidate() {
        assertFalse(BindAddresses.candidates(listOf(itf("wlan0", "0.0.0.0", "192.168.0.10"))).any { it.address == BindAddresses.ANY })
    }

    @Test fun realPortProbeSeesATakenPort() {
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use {
            assertFalse(SystemPortProbe.isFree("127.0.0.1", it.localPort))
        }
    }
}

/** V-AC-070: 직접 띄운 통로 주소 — https만, 사설 주소 거부. */
class PublicUrlTest {
    @Test fun acceptsPublicHttpsAndNormalizes() {
        assertEquals("https://phone.example.com", PublicUrl.normalize("https://phone.example.com"))
        assertEquals("https://phone.example.com", PublicUrl.normalize("  HTTPS://Phone.Example.COM.:443/ "))
        assertEquals("https://phone.example.com:8443", PublicUrl.normalize("https://phone.example.com:8443/"))
        assertEquals("https://8.8.8.8", PublicUrl.normalize("https://8.8.8.8"))
        assertEquals("https://[2606:4700::1111]:8443", PublicUrl.normalize("https://[2606:4700::1111]:8443"))
        assertEquals("https://[2001:4860:4860::8888]", PublicUrl.normalize("https://[2001:4860:4860::8888]"))
        assertEquals("https://xn--9t4b11yi5a.example.com", PublicUrl.normalize("https://테스트.example.com"))
        assertEquals("https://a-b.tail1234.ts.net", PublicUrl.normalize("https://a-b.tail1234.ts.net"))
    }

    @Test fun rejectsWhatIsNotPlainHttpsRoot() {
        listOf(
            "", "phone.example.com", "http://phone.example.com", "ftp://phone.example.com", "https://", "https:///x",
            "https://user@phone.example.com", "https://user:pw@phone.example.com", "https://phone.example.com/mcp",
            "https://phone.example.com?x=1", "https://phone.example.com#f", "https://phone.example.com:0",
            "https://phone.example.com:70000", "https://phone.example.com:", "https://phone.example.com:ab",
            "https://a b.example.com", "https://phone.example.com\\@10.0.0.1", "https://%31%30.0.0.1", "https://ex_ample.com",
            "https://-a.example.com", "https://a..example.com",
        ).forEach { assertNull(PublicUrl.normalize(it), it) }
    }

    @Test fun rejectsPrivateAndLocalHosts() {
        listOf(
            "https://localhost", "https://localhost:8765", "https://a.localhost", "https://nas", "https://phone.local",
            "https://router.lan", "https://db.internal", "https://pi.home.arpa",
            "https://10.0.0.1", "https://127.0.0.1", "https://172.16.0.1", "https://172.31.255.1", "https://192.168.0.10",
            "https://169.254.1.1", "https://100.64.0.1", "https://0.0.0.0", "https://224.0.0.1", "https://255.255.255.255",
            "https://192.0.2.1", "https://198.51.100.1", "https://203.0.113.1", "https://198.18.0.1",
            // IP로 읽히는 숫자 꼴
            "https://127.1", "https://2130706433", "https://0x7f.0.0.1", "https://0x7f000001", "https://010.0.0.1",
            "https://192.168.1.256", "https://１２７.0.0.1", "https://127。0。0。1",
            // IPv6
            "https://[::1]", "https://[::]", "https://[fe80::1]", "https://[fc00::1]", "https://[fd12:3456::1]",
            "https://[::ffff:192.168.0.1]", "https://[::ffff:7f00:1]", "https://[2001:db8::1]", "https://[2002:c0a8:1::1]",
            "https://[64:ff9b::a00:1]", "https://[2001::1]", "https://[2001:10::1]", "https://[2001:2f::1]",
            "https://[2001:2::1]", "https://[3fff:0::1]", "https://[3fff:fff::1]", "https://[ff02::1]", "https://[fe80::1%25wlan0]", "https://[zz::1]", "https://::1",
        ).forEach { assertNull(PublicUrl.normalize(it), it) }
    }
}
