package io.github.yesman9692.errandy.safety.tools.screen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 실기 보완 5: 한글 별칭(정확 일치만). 열 수 있는 앱 필터·닫힌 쪽 원칙은 그대로. */
class AppMatchAliasTest {
    private fun c(pkg: String, vararg labels: String) = AppMatch.Cand(pkg, labels.toList())
    private val youtube = c("com.google.android.youtube", "YouTube", "YouTube", "YouTube")
    private val chrome = c("com.android.chrome", "Chrome", "Chrome", "Chrome")
    private val maps = c("com.google.android.apps.maps", "Maps", "Maps", "Maps")
    private val nmap = c("com.nhn.android.nmap", "네이버 지도", "네이버 지도", "Naver Map")
    private val gallery = c("com.sec.android.gallery3d", "Gallery", "갤러리", "Gallery")
    private val photos = c("com.google.android.apps.photos", "Photos", "Google Photos", "Photos")
    private val bank = c("com.kbstar.kbbank", "KB스타뱅킹", "KB스타뱅킹", "KB Star Banking")
    private val all = listOf(youtube, chrome, maps, nmap, gallery, photos, bank)
    private val openable: (String) -> Boolean = { it != "com.kbstar.kbbank" }

    private fun pkgOf(r: AppMatch.Result) = (r as AppMatch.Result.Found).pick.pkg

    @Test fun koreanNameFindsEnglishLabelledApp() {
        assertEquals("com.google.android.youtube", pkgOf(AppMatch.resolve("유튜브", all, openable)))
        assertEquals("com.android.chrome", pkgOf(AppMatch.resolve(" 크롬 ", all, openable)))
    }

    @Test fun aliasIsExactOnlyNotPartial() {
        // "유튜브 프리미엄"처럼 별칭이 일부일 뿐이면 별칭으로 풀지 않는다(기존 부분 일치도 못 찾음)
        assertTrue(AppMatch.resolve("유튜브 프리미엄", all, openable) is AppMatch.Result.NotFound)
        assertTrue(AppMatch.resolve("튜브", all, openable) is AppMatch.Result.NotFound)
    }

    @Test fun tierPrefersFirstInstalledGroup() {
        assertEquals("삼성 갤러리가 있으면 그것", "com.sec.android.gallery3d", pkgOf(AppMatch.resolve("갤러리", all, openable)))
        assertEquals("갤러리가 없으면 다음 묶음", "com.google.android.apps.photos", pkgOf(AppMatch.resolve("갤러리", listOf(photos, chrome), openable)))
    }

    @Test fun sameTierWithSeveralOpenableIsAmbiguousWithOnlyOpenableCandidates() {
        val r = AppMatch.resolve("지도", all, openable)
        val a = r as AppMatch.Result.Ambiguous
        assertEquals(setOf("com.google.android.apps.maps", "com.nhn.android.nmap"), a.picks.map { it.pkg }.toSet())
    }

    @Test fun aliasHitThatIsNotOpenableIsNotFoundAndDoesNotFallBack() {
        // 첫 묶음 앱이 설치돼 있지만 열 수 없으면(차단·허용 안 됨) 다음 묶음이나 부분 일치로 내려가지 않는다
        val r = AppMatch.resolve("갤러리", all) { it != "com.sec.android.gallery3d" }
        assertTrue(r is AppMatch.Result.NotFound)
        assertEquals("com.sec.android.gallery3d", (r as AppMatch.Result.NotFound).blockedPkg)
    }

    @Test fun noAliasForFinancialNames() {
        assertTrue(AppMatch.resolve("은행", all, openable) is AppMatch.Result.NotFound)
        assertTrue(AppMatch.ALIASES.keys.none { it.contains("은행") || it.contains("토스") || it.contains("페이") })
    }

    @Test fun existingExactLabelWinsOverAlias() {
        // 라벨이 정확히 "지도"인 앱이 있으면 별칭 표보다 먼저 그것으로 찾는다
        val labelled = c("com.google.android.apps.maps", "Maps", "지도", "Maps")
        assertEquals("com.google.android.apps.maps", pkgOf(AppMatch.resolve("지도", listOf(labelled, nmap), openable)))
    }
}
