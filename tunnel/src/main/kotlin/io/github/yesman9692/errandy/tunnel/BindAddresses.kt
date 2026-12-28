package io.github.yesman9692.errandy.tunnel

import io.github.yesman9692.errandy.contracts.BindCandidate
import io.github.yesman9692.errandy.contracts.ChannelKind
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket

/** 네트워크 인터페이스 하나(시험에서 만들 수 있게 [NetworkInterface]를 옮겨 담은 것). */
data class NetIf(val name: String, val up: Boolean, val loopback: Boolean, val addresses: List<InetAddress>)

fun interface InterfaceSource {
    fun interfaces(): List<NetIf>
}

/** 지금 기기의 인터페이스. 읽지 못하면 빈 목록(= 후보 없음). */
object SystemInterfaceSource : InterfaceSource {
    override fun interfaces(): List<NetIf> = try {
        NetworkInterface.getNetworkInterfaces()?.toList().orEmpty().map {
            NetIf(it.name, it.isUp, it.isLoopback, it.inetAddresses.toList())
        }
    } catch (_: IOException) {
        emptyList()
    }
}

/**
 * 서버를 묶을 주소 후보(V-FR-002). 이름으로 와이파이(같은 망)·VPN을 가르고, 그 밖(이동통신 rmnet·ccmni,
 * clat `v4-*`, p2p, dummy 등)은 후보로 내지 않는다. IPv4만.
 */
object BindAddresses {
    const val LOOPBACK = "127.0.0.1"

    /** 모든 인터페이스. 후보에 절대 넣지 않는다 — 사람이 경고를 보고 [io.github.yesman9692.errandy.contracts.ChannelConfig.bindAddress]에 직접 적을 때만. */
    const val ANY = "0.0.0.0"

    private val wifi = Regex("^(wlan|swlan|ap|eth)\\d+$")
    private val vpn = Regex("^(tun|ppp|wg|tailscale)\\d*$")

    fun kindOf(interfaceName: String): ChannelKind? = when {
        wifi.matches(interfaceName) -> ChannelKind.WIFI
        vpn.matches(interfaceName) -> ChannelKind.VPN
        else -> null
    }

    /** 와이파이 먼저(wlan → swlan → ap → eth), 그다음 VPN. */
    fun candidates(interfaces: List<NetIf>): List<BindCandidate> = interfaces
        .filter { it.up && !it.loopback }
        .flatMap { itf ->
            val kind = kindOf(itf.name) ?: return@flatMap emptyList()
            itf.addresses.filterIsInstance<Inet4Address>()
                .filter { usable(it) }
                .map { BindCandidate(kind, it.hostAddress.orEmpty(), itf.name) }
        }
        .sortedWith(compareBy({ it.kind != ChannelKind.WIFI }, { rank(it.interfaceName) }, { it.interfaceName }, { it.address }))

    /**
     * 사람이 [address]를 직접 적었을 때 받아도 되나: 지금 켜진 그 종류의 인터페이스에 있는 주소여야 한다.
     * VPN은 후보에 내지 않는 공인 주소도 직접 적으면 받는다(화면이 `0.0.0.0`처럼 경고한 뒤 — 검수 M-4).
     * 와이파이는 후보만.
     */
    fun accepts(interfaces: List<NetIf>, kind: ChannelKind, address: String): Boolean =
        candidates(interfaces).any { it.kind == kind && it.address == address } ||
            kind == ChannelKind.VPN && interfaces.any { itf ->
                itf.up && !itf.loopback && kindOf(itf.name) == ChannelKind.VPN &&
                    itf.addresses.any { it is Inet4Address && !it.isLoopbackAddress && !it.isAnyLocalAddress && it.hostAddress == address }
            }

    private fun rank(name: String) = listOf("wlan", "swlan", "ap", "eth").indexOfFirst { name.startsWith(it) }

    private fun usable(a: Inet4Address): Boolean {
        if (a.isLoopbackAddress || a.isLinkLocalAddress || a.isAnyLocalAddress || a.isMulticastAddress) return false
        val b = a.address.map { it.toInt() and 0xff }
        if (b[0] == 192 && b[1] == 0 && b[2] == 0) return false               // 464xlat(clat)
        // 서버는 평문 http라 인터넷에서 바로 닿을 수 있는 공인 주소에는 묶지 않는다(VPN 암호화는 VPN 서버까지뿐, 검수 M-4).
        return a.isSiteLocalAddress || (b[0] == 100 && b[1] in 64..127)
    }
}

fun interface PortProbe {
    /** [address]:[port]에 지금 묶을 수 있나. */
    fun isFree(address: String, port: Int): Boolean
}

object SystemPortProbe : PortProbe {
    override fun isFree(address: String, port: Int): Boolean = try {
        ServerSocket().use { it.bind(InetSocketAddress(InetAddress.getByName(address), port)) }
        true
    } catch (_: IOException) {
        false
    }
}
