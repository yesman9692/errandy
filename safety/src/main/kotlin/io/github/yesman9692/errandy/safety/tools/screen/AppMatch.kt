package io.github.yesman9692.errandy.safety.tools.screen

import java.text.Normalizer
import java.util.Locale

/**
 * phone_open_app의 앱 찾기 규칙 (0.2.3, 순수 함수라 JVM 시험이 된다).
 * 순서: 패키지 이름 -> 앱 이름이 정확히 같은 것 -> 이름에 포함하는 것. 각 단계에서 후보가 하나뿐이면 그것을 연다.
 * 한글·영문 이름을 모두 비교한다(후보마다 현재 언어 이름·한국어 이름·영어 이름을 [Cand.labels]로 받는다).
 *
 * 실기 보완 5: 기기 라벨이 영어뿐인 앱(YouTube·Chrome 등)을 한글로 부를 수 있게 별칭 표([ALIASES])를 쓴다. 이름이 **정확히** 같을 때만(부분 일치 없음),
 * 패키지 이름·기기 라벨 정확 일치 다음 순서이고, 별칭이 가리키는 앱이 하나도 설치돼 있지 않으면 기존 부분 일치로 내려간다. 열 수 있는 앱 필터는 그대로 건다.
 *
 * 닫힌 쪽 원칙(L-13): 차단·보호 앱은 "없는 앱"과 구분되지 않아야 한다.
 *  - 모호함(후보가 여럿)은 열 수 있는 앱만 세고, 후보 목록에도 열 수 있는 앱만 넣는다 -> 차단 앱 존재가 목록·개수로 새지 않는다.
 *  - 어느 단계에서 맞는 앱이 있는데 전부 열 수 없는 앱이면 다음(더 느슨한) 단계로 내려가지 않고 NotFound다 - 엉뚱한 다른 앱을 대신 열지 않는다.
 */
object AppMatch {
    /** @property labels 같은 앱의 이름들(현재 언어 이름이 맨 앞). 비교는 모두 한다. */
    class Cand(val pkg: String, val labels: List<String>)

    class Pick(val pkg: String, val label: String)

    sealed class Result {
        class Found(val pick: Pick) : Result()
        /**
         * @property blockedPkgs 맞는 앱이 있었지만 모두 열 수 없는 앱(차단·보호)이라 못 찾은 것으로 처리한 경우 그 패키지 전부(PC로 보내지 않는다).
         * @property exact 열 수 없는 앱이 **정확한** 이름·패키지·별칭으로 맞았다. 이름 일부만 맞은 것은 false("없음"으로 답한다).
         * @property named [exact] 가운데 별칭이 아니라 그 앱의 이름이나 패키지가 맞은 것.
         */
        class NotFound(val blockedPkgs: List<String> = emptyList(), val exact: Boolean = false, val named: Boolean = false) : Result() {
            /** 기록용으로 하나만 볼 때. */
            val blockedPkg: String? = blockedPkgs.firstOrNull()
        }
        class Ambiguous(val picks: List<Pick>) : Result()
    }

    /**
     * 한글 별칭(정규화한 꼴) -> 우선순위 묶음들(앞 묶음의 앱이 설치돼 있으면 그 묶음에서만 고른다). 같은 묶음 안에 둘 이상 열 수 있으면 모호함(후보 목록)으로 답한다.
     * 금융·결제·인증 앱 이름은 넣지 않는다(차단 앱은 어차피 열 수 없다).
     */
    val ALIASES: Map<String, List<List<String>>> = mapOf(
        "유튜브" to listOf(listOf("com.google.android.youtube")),
        "크롬" to listOf(listOf("com.android.chrome")),
        "구글 지도" to listOf(listOf("com.google.android.apps.maps")),
        "구글지도" to listOf(listOf("com.google.android.apps.maps")),
        "지도" to listOf(listOf("com.google.android.apps.maps", "com.nhn.android.nmap", "net.daum.android.map")),
        "네이버" to listOf(listOf("com.nhn.android.search")),
        "쿠팡" to listOf(listOf("com.coupang.mobile")),
        "쿠팡이츠" to listOf(listOf("com.coupang.mobile.eats", "com.coupang.eats")),
        "배민" to listOf(listOf("com.sampleapp")),
        "배달의민족" to listOf(listOf("com.sampleapp")),
        "배달의 민족" to listOf(listOf("com.sampleapp")),
        "당근" to listOf(listOf("com.towneers.www")),
        "당근마켓" to listOf(listOf("com.towneers.www")),
        "인스타" to listOf(listOf("com.instagram.android")),
        "인스타그램" to listOf(listOf("com.instagram.android")),
        "갤러리" to listOf(listOf("com.sec.android.gallery3d"), listOf("com.google.android.apps.photos")),
        "카메라" to listOf(listOf("com.sec.android.app.camera"), listOf("com.google.android.GoogleCamera", "com.android.camera2", "com.android.camera")),
        "메모" to listOf(listOf("com.samsung.android.app.notes"), listOf("com.google.android.keep")),
        "계산기" to listOf(listOf("com.sec.android.app.popupcalculator"), listOf("com.google.android.calculator")),
        "시계" to listOf(listOf("com.sec.android.app.clockpackage"), listOf("com.google.android.deskclock")),
        "설정" to listOf(listOf("com.android.settings")),
    )

    fun norm(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFC).trim().replace(Regex("\\s+"), " ").lowercase(Locale.ROOT)

    private fun displayLabel(c: Cand): String = c.labels.firstOrNull { it.isNotBlank() } ?: c.pkg

    fun resolve(query: String, cands: List<Cand>, openable: (String) -> Boolean): Result {
        val q = norm(query)
        if (q.isEmpty()) return Result.NotFound()

        fun decide(hits: List<Cand>, exact: Boolean = true, named: Boolean = false): Result {
            val byPkg = LinkedHashMap<String, Cand>()
            for (h in hits) byPkg.putIfAbsent(h.pkg, h)
            val open = byPkg.values.filter { openable(it.pkg) }
            return when {
                open.isEmpty() -> Result.NotFound(byPkg.keys.toList(), exact, named)
                open.size == 1 -> Result.Found(Pick(open[0].pkg, displayLabel(open[0])))
                else -> Result.Ambiguous(open.map { Pick(it.pkg, displayLabel(it)) })
            }
        }

        cands.filter { norm(it.pkg) == q }.takeIf { it.isNotEmpty() }?.let { return decide(it, named = true) }
        cands.filter { c -> c.labels.any { norm(it) == q } }.takeIf { it.isNotEmpty() }?.let { return decide(it, named = true) }
        // 한글 별칭(정확 일치): 설치된 앱이 있는 첫 우선순위 묶음에서만 고른다. 있는데 열 수 없으면 더 느슨한 단계로 내려가지 않는다(decide).
        ALIASES[q]?.let { tiers ->
            for (tier in tiers) {
                val hits = cands.filter { c -> tier.any { norm(c.pkg) == norm(it) } }
                if (hits.isNotEmpty()) return decide(hits)
            }
        }
        cands.filter { c -> c.labels.any { norm(it).contains(q) } }.takeIf { it.isNotEmpty() }?.let { return decide(it, exact = false) }
        return Result.NotFound()
    }
}
