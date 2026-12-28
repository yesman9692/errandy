package io.github.yesman9692.errandy.tunnel

import java.net.IDN
import java.net.Inet4Address
import java.net.InetAddress
import java.net.UnknownHostException

/**
 * 공개 주소 형식 검사(직접 띄운 통로, V-AC-070): https만, 루트 주소만, 사설·예약 주소 거부.
 * 설계서 3.4대로 **형식 검사만** 한다(이름을 DNS로 풀지 않는다).
 */
object PublicUrl {
    private val privateSuffixes = listOf(".localhost", ".local", ".localdomain", ".lan", ".internal", ".home.arpa", ".invalid")
    private val label = Regex("^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?$")
    private val numericLabel = Regex("^(\\d+|0x[0-9a-f]*)$")

    /** 맞으면 `https://host[:port]`(소문자, 443 생략, 끝 `/` 없음), 틀리면 null. */
    fun normalize(input: String): String? {
        val s = input.trim()
        if (s.any { it.isWhitespace() || it.isISOControl() || it == '\\' }) return null
        if (!s.startsWith("https://", ignoreCase = true)) return null
        val rest = s.substring("https://".length)
        val end = rest.indexOfFirst { it == '/' || it == '?' || it == '#' }
        val authority = if (end < 0) rest else rest.substring(0, end)
        val tail = if (end < 0) "" else rest.substring(end)
        if (tail != "" && tail != "/") return null
        if (authority.isEmpty() || '@' in authority || '%' in authority) return null

        val host: String
        val portPart: String
        if (authority.startsWith("[")) {
            val close = authority.indexOf(']')
            if (close < 0) return null
            host = authority.substring(1, close)
            portPart = authority.substring(close + 1)
        } else {
            if (authority.count { it == ':' } > 1) return null
            val colon = authority.indexOf(':')
            host = if (colon < 0) authority else authority.substring(0, colon)
            portPart = if (colon < 0) "" else authority.substring(colon)
        }
        val port = when {
            portPart.isEmpty() -> null
            !portPart.startsWith(":") -> return null
            else -> portPart.substring(1).takeIf { p -> p.length in 1..5 && p.all { it in '0'..'9' } }
                ?.toInt()?.takeIf { it in 1..65535 } ?: return null
        }
        val canonicalHost = if (authority.startsWith("[")) ipv6(host) else name(host)
        return canonicalHost?.let { "https://$it" + (port?.takeIf { p -> p != 443 }?.let { p -> ":$p" } ?: "") }
    }

    private fun name(raw: String): String? {
        if (raw.isEmpty()) return null
        val ascii = try {
            IDN.toASCII(raw, IDN.ALLOW_UNASSIGNED).lowercase().removeSuffix(".")
        } catch (_: IllegalArgumentException) {
            return null
        }
        if (ascii.length > 253) return null
        val labels = ascii.split('.')
        if (labels.size < 2 || labels.any { !label.matches(it) }) return null      // 한 마디 이름은 내부망 이름
        // 마지막 마디가 숫자면 해석기가 IP로 읽는다(127.1, 0x7f.1 …) → 정확한 점 4마디 10진수만 받는다.
        if (numericLabel.matches(labels.last())) {
            val octets = labels.map { l ->
                if (l.length > 1 && l.startsWith("0")) return null
                l.toIntOrNull()?.takeIf { it in 0..255 } ?: return null
            }
            return if (octets.size == 4 && publicV4(octets)) ascii else null
        }
        if (privateSuffixes.any { ascii.endsWith(it) }) return null
        return ascii
    }

    private fun ipv6(raw: String): String? {
        // ':'이 있는 글자열은 주소 글자로만 해석된다(DNS 조회 없음).
        if (':' !in raw || raw.any { !(it.isDigit() || it.lowercaseChar() in 'a'..'f' || it == ':' || it == '.') }) return null
        val a = try {
            InetAddress.getByName(raw)
        } catch (_: UnknownHostException) {
            return null
        }
        if (a is Inet4Address) {                                                   // ::ffff:a.b.c.d
            val o = a.address.map { it.toInt() and 0xff }
            return if (publicV4(o)) o.joinToString(".") else null
        }
        val b = a.address.map { it.toInt() and 0xff }
        val globalUnicast = b[0] and 0xe0 == 0x20                                   // 2000::/3
        return if (globalUnicast && !specialV6(b)) "[${raw.lowercase()}]" else null
    }

    /** 2000::/3 안의 공개 주소가 아닌 대역. */
    private fun specialV6(b: List<Int>): Boolean {
        val first = b[0] shl 8 or b[1]
        val second = b[2] shl 8 or b[3]
        return when {
            first == 0x2002 -> true                                                 // 6to4: 안에 사설 IPv4를 숨길 수 있다
            first == 0x3fff -> b[2] and 0xf0 == 0                                   // 문서용 3fff::/20
            first != 0x2001 -> false
            second == 0x0000 -> true                                                // Teredo 2001::/32
            second == 0x0db8 -> true                                                // 문서용 2001:db8::/32
            second == 0x0002 -> b[4] == 0 && b[5] == 0                              // 벤치마크 2001:2::/48
            else -> second and 0xfff0 == 0x0010 || second and 0xfff0 == 0x0020      // ORCHID 2001:10::/28, 2001:20::/28
        }
    }

    private fun publicV4(o: List<Int>): Boolean {
        val (a, b, c) = o
        return !(
            a == 0 || a == 10 || a == 127 || a >= 224 ||
                (a == 100 && b in 64..127) ||
                (a == 169 && b == 254) ||
                (a == 172 && b in 16..31) ||
                (a == 192 && b == 0 && (c == 0 || c == 2)) ||
                (a == 192 && b == 168) ||
                (a == 198 && b in 18..19) ||
                (a == 198 && b == 51 && c == 100) ||
                (a == 203 && b == 0 && c == 113)
            )
    }
}
