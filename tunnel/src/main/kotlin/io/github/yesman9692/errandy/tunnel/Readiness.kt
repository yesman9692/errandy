package io.github.yesman9692.errandy.tunnel

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/*
 * 새 빠른 터널 이름은 공개 DNS에 몇 분 뒤에야 잡힌다(M0 약 2분, 2026-12-18 실측 7~15분). 그 전에 폰의 해석기로 물으면 "없는 이름"이
 * 폰에 캐시돼, 곧 열릴 claude.ai 인가 페이지까지 못 열 수 있다. 그래서 먼저 DoH로(폰 캐시를 거치지 않고)
 * 이름이 생겼는지 보고, 생긴 뒤에야 그 주소를 직접 부른다(설계서 1.2 ⑤).
 */

enum class DnsAnswer { RESOLVED, NOT_YET, UNKNOWN }

fun interface DnsCheck {
    suspend fun lookup(host: String): DnsAnswer
}

fun interface ReachCheck {
    /** [publicBaseUrl]로 바깥을 한 바퀴 돌아 닿나. */
    suspend fun reachable(publicBaseUrl: String): Boolean
}

class DohDnsCheck(private val endpoint: String = "https://cloudflare-dns.com/dns-query") : DnsCheck {
    override suspend fun lookup(host: String): DnsAnswer = runInterruptible(Dispatchers.IO) {
        try {
            val c = URL("$endpoint?name=$host&type=A").openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 5_000
                c.readTimeout = 5_000
                c.setRequestProperty("Accept", "application/dns-json")
                if (c.responseCode != 200) DnsAnswer.UNKNOWN
                else parse(c.inputStream.bufferedReader().use { it.readText() })
            } finally {
                c.disconnect()
            }
        } catch (_: IOException) {
            DnsAnswer.UNKNOWN
        }
    }

    companion object {
        private val status = Regex("\"Status\"\\s*:\\s*(\\d+)")
        private val addressRecord = Regex("\"type\"\\s*:\\s*1(?!\\d)")

        fun parse(json: String): DnsAnswer {
            // 0 = 정상, 3 = 없는 이름. SERVFAIL(2)·REFUSED(5) 따위는 알 수 없는 것이다(검수 L-4).
            val code = status.find(json)?.groupValues?.get(1)
            if (code != "0" && code != "3") return DnsAnswer.UNKNOWN
            // "Question"에도 type 1이 있으니 "Answer" 뒤만 본다.
            val at = json.indexOf("\"Answer\"")
            return if (at >= 0 && addressRecord.containsMatchIn(json.substring(at))) DnsAnswer.RESOLVED else DnsAnswer.NOT_YET
        }
    }
}

/**
 * 보호 자원 메타데이터를 불러 본다. 이 시점에는 폰 서버가 아직 안 떠 있을 수 있어(통로 → 서버 순서)
 * **응답이 오기만 하면** 닿은 것으로 본다(502 = 터널은 이어졌고 폰 서버만 없음). 530은 터널이 아직 안 이어진 것.
 */
class HttpReachCheck(private val path: String = "/.well-known/oauth-protected-resource") : ReachCheck {
    override suspend fun reachable(publicBaseUrl: String): Boolean = runInterruptible(Dispatchers.IO) {
        try {
            val c = URL(publicBaseUrl + path).openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 5_000
                c.readTimeout = 5_000
                c.instanceFollowRedirects = false
                c.responseCode.let { it > 0 && it != 530 }
            } finally {
                c.disconnect()
            }
        } catch (_: IOException) {
            false
        }
    }
}
